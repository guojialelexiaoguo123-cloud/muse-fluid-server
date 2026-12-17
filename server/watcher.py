#!/usr/bin/env python3
"""无头 Chromium 监听：每用户一个独立 Chromium 进程 + 持久 profile 目录。
原因（2026-12-17 实测）：muse.ai 登录凭据 keys 存在浏览器 IndexedDB
(hatch-cvm-credentials)，只上传 Cookie 到服务器会导致 Noise WebSocket 被拒、
页面卡在 Warming up、审批卡永不出现。必须在服务器浏览器里完成登录，
凭据落在该用户 profile 里持久保存。
登录中继：App 输入手机号/邮箱与验证码，服务器浏览器填表完成登录。
通过 CDP 周期扫描审批卡，抓到摘要回调 on_approval(user_id, summary, short)；
decide(user_id, decision) 注入点击批准/拒绝并确认卡片消失。
纯标准库：内置最小 WebSocket 客户端连 CDP。"""
import base64, hashlib, json, os, shutil, socket, struct, subprocess, threading, time, urllib.request, urllib.parse

CHROMIUM = os.environ.get("CHROMIUM", "chromium")
BASE_PORT = int(os.environ.get("CDP_BASE_PORT", "19222"))
PROFILES = os.environ.get("CHROME_PROFILES", "/opt/muse-fluid-server/profiles")
MAX_USERS = int(os.environ.get("MAX_ONLINE_USERS", "12"))

SCAN_JS = r"""
(() => {
  let btn = document.querySelector('[data-hatch-approval-primary-action="true"]');
  if (!btn) btn = [...document.querySelectorAll('button')]
    .find(b => (b.innerText||'').trim() === '允许一次');
  if (!btn) return null;
  let card = btn;
  for (let i = 0; i < 8 && card.parentElement; i++) {
    card = card.parentElement;
    if ((card.innerText || '').length > 40) break;
  }
  const lines = (card.innerText || '').split('\n').map(s => s.trim()).filter(Boolean)
    .filter(s => !/^(允许一次|总是允许.*|拒绝|查看详情|需要批准.*|你可以继续输入.*)$/.test(s));
  const summary = lines.join(' ').slice(0, 300) || 'Muse 需要批准';
  let short = '待批准';
  const m = summary.match(/([a-z0-9-]+\.)+[a-z]{2,}(:\d+)?|\d{1,3}(\.\d{1,3}){3}(:\d+)?/i);
  if (m) short = m[0].slice(0, 18);
  else if (lines[0]) short = lines[0].slice(0, 12);
  return JSON.stringify({summary, short});
})()
"""
CLICK_JS = r"""
(decision => {
  let el = null;
  if (decision === 'approve') {
    el = document.querySelector('[data-hatch-approval-primary-action="true"]')
      || [...document.querySelectorAll('button')].find(b => (b.innerText||'').trim() === '允许一次');
  } else {
    el = [...document.querySelectorAll('button')].find(b => (b.innerText||'').trim() === '拒绝')
      || document.querySelector('[data-pel-click="chat_inline_approval_decision"]');
  }
  if (!el) return false;
  el.click(); return true;
})(%s)
"""
GONE_JS = """!document.querySelector('[data-hatch-approval-primary-action="true"]')
  && ![...document.querySelectorAll('button')].some(b => (b.innerText||'').trim() === '允许一次')"""
STATE_JS = r"""
JSON.stringify({url: location.href, title: document.title,
  body: (document.body ? document.body.innerText.slice(0, 200) : ''),
  inputs: [...document.querySelectorAll('input')].map(i =>
    ({type: i.type, ph: i.placeholder || '', ac: i.autocomplete || ''})),
  buttons: [...document.querySelectorAll('button')]
    .map(b => (b.innerText||'').trim().slice(0, 24)).filter(Boolean).slice(0, 12)})
"""
FILL_JS = r"""
(value => {
  const inputs = [...document.querySelectorAll('input')]
    .filter(i => i.offsetParent !== null && !i.disabled);
  if (!inputs.length) return 'no-input';
  const setVal = (el, v) => {
    const proto = Object.getPrototypeOf(el);
    const desc = Object.getOwnPropertyDescriptor(proto, 'value')
      || Object.getOwnPropertyDescriptor(HTMLInputElement.prototype, 'value');
    desc.set.call(el, v);
    el.dispatchEvent(new Event('input', {bubbles: true}));
    el.dispatchEvent(new Event('change', {bubbles: true}));
  };
  // 验证码可能是多个单字符框
  if (inputs.length > 1 && inputs.every(i => (i.maxLength === 1 || i.inputMode === 'numeric'))
      && /^\d+$/.test(value)) {
    inputs.forEach((el, idx) => { el.focus(); setVal(el, value[idx] || ''); });
    return 'filled-multi:' + inputs.length;
  }
  const el = inputs.find(i => /tel|email|text|number/.test(i.type)) || inputs[0];
  el.focus(); setVal(el, value);
  return 'filled:' + el.type + ':' + (el.placeholder || '');
})(%s)
"""
SUBMIT_JS = r"""
(() => {
  const btns = [...document.querySelectorAll('button')].filter(b => !b.disabled);
  const btn = btns.find(b => /继续|登录|确认|验证|下一步|Continue|Log in|Verify|Next/i
    .test((b.innerText||'').trim()))
    || btns.find(b => b.type === 'submit');
  if (!btn) return 'no-button:' + btns.map(b => (b.innerText||'').trim().slice(0,12)).join('|');
  btn.click(); return 'clicked:' + (btn.innerText||'').trim().slice(0, 24);
})()
"""


class WS:
    """最小 RFC6455 客户端（CDP 用）。"""
    def __init__(self, url):
        u = urllib.parse.urlparse(url)
        self.sock = socket.create_connection((u.hostname, u.port), timeout=10)
        key = base64.b64encode(os.urandom(16)).decode()
        req = (f"GET {u.path} HTTP/1.1\r\nHost: {u.hostname}:{u.port}\r\n"
               "Upgrade: websocket\r\nConnection: Upgrade\r\n"
               f"Sec-WebSocket-Key: {key}\r\nSec-WebSocket-Version: 13\r\n\r\n")
        self.sock.sendall(req.encode())
        buf = b""
        while b"\r\n\r\n" not in buf:
            chunk = self.sock.recv(4096)
            if not chunk: raise ConnectionError("ws handshake closed")
            buf += chunk
        if b" 101" not in buf.split(b"\r\n")[0]:
            raise ConnectionError("ws handshake failed: " + buf[:120].decode(errors="ignore"))
        self.buf = buf.split(b"\r\n\r\n", 1)[1]
        self.lock = threading.Lock()

    def send(self, text):
        data = text.encode()
        mask = os.urandom(4)
        head = bytearray([0x81])
        n = len(data)
        if n < 126: head.append(0x80 | n)
        elif n < 65536: head.append(0x80 | 126); head += struct.pack(">H", n)
        else: head.append(0x80 | 127); head += struct.pack(">Q", n)
        masked = bytes(b ^ mask[i % 4] for i, b in enumerate(data))
        with self.lock:
            self.sock.sendall(bytes(head) + mask + masked)

    def _read(self, n):
        while len(self.buf) < n:
            chunk = self.sock.recv(65536)
            if not chunk: raise ConnectionError("ws closed")
            self.buf += chunk
        out, self.buf = self.buf[:n], self.buf[n:]
        return out

    def recv(self):
        payload = b""
        while True:
            b0, b1 = self._read(2)
            fin, op = b0 & 0x80, b0 & 0x0F
            n = b1 & 0x7F
            if n == 126: n = struct.unpack(">H", self._read(2))[0]
            elif n == 127: n = struct.unpack(">Q", self._read(8))[0]
            data = self._read(n) if n else b""
            if op == 9:
                mask = os.urandom(4)
                with self.lock:
                    self.sock.sendall(bytes([0x8A, 0x80 | len(data)]) + mask +
                                      bytes(b ^ mask[i % 4] for i, b in enumerate(data)))
                continue
            if op == 8: raise ConnectionError("ws close frame")
            payload += data
            if fin: return payload.decode(errors="ignore")

    def close(self):
        try: self.sock.close()
        except Exception: pass


class CDP:
    def __init__(self, ws_url):
        self.ws = WS(ws_url)
        self.seq = 0
        self.pending = {}
        self.lock = threading.Lock()
        threading.Thread(target=self._reader, daemon=True).start()

    def _reader(self):
        try:
            while True:
                msg = json.loads(self.ws.recv())
                mid = msg.get("id")
                if mid in self.pending:
                    ev, box = self.pending.pop(mid)
                    box.append(msg); ev.set()
        except Exception:
            for ev, box in list(self.pending.values()):
                box.append({"error": {"message": "cdp disconnected"}}); ev.set()
            self.pending.clear()

    def call(self, method, params=None, session_id=None, timeout=20):
        with self.lock:
            self.seq += 1
            mid = self.seq
        ev, box = threading.Event(), []
        self.pending[mid] = (ev, box)
        payload = {"id": mid, "method": method, "params": params or {}}
        if session_id: payload["sessionId"] = session_id
        self.ws.send(json.dumps(payload))
        if not ev.wait(timeout):
            self.pending.pop(mid, None)
            raise TimeoutError(method)
        msg = box[0]
        if "error" in msg: raise RuntimeError(f"{method}: {msg['error']}")
        return msg.get("result", {})


def parse_cookies(header):
    out = []
    for part in header.split(";"):
        part = part.strip()
        if "=" in part:
            name, value = part.split("=", 1)
            if name.strip():
                out.append({"name": name.strip(), "value": value.strip(),
                            "url": "https://muse.ai", "secure": True})
    return out


class Watcher:
    def __init__(self, on_approval):
        self.on_approval = on_approval
        self.users = {}   # user_id -> {proc, cdp, session_id, port, last_hash, last_diag, login_state}
        self.lock = threading.Lock()
        threading.Thread(target=self._scan_loop, daemon=True).start()

    # ---------- 浏览器生命周期 ----------
    def _profile_dir(self, user_id):
        return os.path.join(PROFILES, f"user-{user_id}")

    def _ensure_user(self, user_id):
        """确保该用户 Chromium 在跑，返回 user dict（调用方持锁）。"""
        u = self.users.get(user_id)
        if u and u["proc"].poll() is None:
            return u
        if user_id not in self.users and len(self.users) >= MAX_USERS:
            raise RuntimeError(f"online user limit {MAX_USERS} reached")
        port = BASE_PORT + (user_id % 500)
        profile = self._profile_dir(user_id)
        os.makedirs(profile, exist_ok=True)
        proc = subprocess.Popen(
            [CHROMIUM, "--headless=new", "--no-sandbox", "--disable-gpu",
             "--disable-dev-shm-usage", "--disable-extensions", "--mute-audio",
             "--window-size=1280,900",
             f"--remote-debugging-port={port}", f"--user-data-dir={profile}",
             "about:blank"],
            stdout=open(f"/tmp/muse-fluid-chrome-{user_id}.log", "ab"),
            stderr=subprocess.STDOUT)
        version = None
        deadline = time.time() + 30
        while time.time() < deadline:
            try:
                with urllib.request.urlopen(f"http://127.0.0.1:{port}/json/version", timeout=2) as r:
                    version = json.load(r); break
            except Exception:
                time.sleep(0.5)
        if not version:
            proc.terminate()
            raise RuntimeError("chromium did not start")
        cdp = CDP(version["webSocketDebuggerUrl"])
        target = cdp.call("Target.createTarget", {"url": "about:blank"})["targetId"]
        session = cdp.call("Target.attachToTarget",
                           {"targetId": target, "flatten": True})["sessionId"]
        cdp.call("Network.enable", session_id=session)
        cdp.call("Page.enable", session_id=session)
        try: cdp.call("Emulation.setFocusEmulationEnabled", {"enabled": True}, session_id=session)
        except Exception: pass
        u = {"proc": proc, "cdp": cdp, "session_id": session, "port": port,
             "last_hash": None, "last_diag": 0, "login_state": "idle"}
        self.users[user_id] = u
        print(f"watcher: user {user_id} browser started port={port}", flush=True)
        return u

    def _evaluate(self, u, js, timeout=20):
        r = u["cdp"].call("Runtime.evaluate",
                          {"expression": js, "returnByValue": True, "awaitPromise": True},
                          session_id=u["session_id"], timeout=timeout)
        return r.get("result", {}).get("value")

    def _state(self, u):
        raw = self._evaluate(u, STATE_JS)
        return json.loads(raw) if raw else {}

    def _navigate(self, u, url="https://muse.ai/"):
        u["cdp"].call("Page.navigate", {"url": url}, session_id=u["session_id"])

    def attach(self, user_id, cookie_header=None):
        """恢复监听：启动用户浏览器并打开 muse.ai（profile 里已有登录凭据）。
        cookie_header 仅作兼容：注入 Cookie（单独靠它无法完成 WS 连接）。"""
        with self.lock:
            u = self._ensure_user(user_id)
            if cookie_header:
                cookies = parse_cookies(cookie_header)
                if cookies:
                    u["cdp"].call("Network.setCookies", {"cookies": cookies},
                                  session_id=u["session_id"])
                    print(f"watcher: user {user_id} injected {len(cookies)} cookies", flush=True)
            self._navigate(u)
        print(f"watcher: user {user_id} attached", flush=True)

    def detach(self, user_id, wipe_profile=False):
        with self.lock:
            u = self.users.pop(user_id, None)
            if u:
                try: u["cdp"].ws.close()
                except Exception: pass
                try:
                    u["proc"].terminate()
                    u["proc"].wait(timeout=5)
                except Exception:
                    try: u["proc"].kill()
                    except Exception: pass
            if wipe_profile:
                shutil.rmtree(self._profile_dir(user_id), ignore_errors=True)
        print(f"watcher: user {user_id} detached wipe={wipe_profile}", flush=True)

    # ---------- 登录中继 ----------
    def login_start(self, user_id):
        with self.lock:
            u = self._ensure_user(user_id)
            self._navigate(u)
            u["login_state"] = "identity"
        time.sleep(4)
        st = self._state(u)
        print(f"watcher: user {user_id} login_start title={st.get('title')} "
              f"inputs={st.get('inputs')} buttons={st.get('buttons')}", flush=True)
        return st

    def login_identity(self, user_id, identity):
        with self.lock:
            u = self._ensure_user(user_id)
        print(f"watcher: user {user_id} fill identity ->",
              self._evaluate(u, FILL_JS % json.dumps(identity)), flush=True)
        time.sleep(0.5)
        print(f"watcher: user {user_id} submit identity ->",
              self._evaluate(u, SUBMIT_JS), flush=True)
        u["login_state"] = "code"
        time.sleep(4)
        st = self._state(u)
        print(f"watcher: user {user_id} after identity title={st.get('title')} "
              f"inputs={st.get('inputs')} body={st.get('body','')[:120]!r}", flush=True)
        return st

    def login_code(self, user_id, code):
        with self.lock:
            u = self._ensure_user(user_id)
        print(f"watcher: user {user_id} fill code ->",
              self._evaluate(u, FILL_JS % json.dumps(code)), flush=True)
        time.sleep(0.5)
        print(f"watcher: user {user_id} submit code ->",
              self._evaluate(u, SUBMIT_JS), flush=True)
        # 等登录完成：页面出现聊天界面 / 不再是登录表单
        for i in range(15):
            time.sleep(2)
            st = self._state(u)
            body = st.get("body", "")
            if "Warming up" in body or "Chats" in body or "Message" in body:
                # 再等 WS 连上、聊天加载
                time.sleep(6)
                st = self._state(u)
                u["login_state"] = "done"
                print(f"watcher: user {user_id} login done title={st.get('title')} "
                      f"body={st.get('body','')[:160]!r}", flush=True)
                return True, st
            print(f"watcher: user {user_id} login wait {i} body={body[:100]!r}", flush=True)
        u["login_state"] = "failed"
        return False, self._state(u)

    def login_state(self, user_id):
        with self.lock:
            u = self.users.get(user_id)
        if not u:
            return {"state": "idle"}
        try:
            st = self._state(u)
        except Exception as e:
            return {"state": u["login_state"], "error": str(e)}
        st["state"] = u["login_state"]
        return st

    # ---------- 审批扫描 ----------
    def _scan_loop(self):
        while True:
            time.sleep(2)
            with self.lock:
                items = list(self.users.items())
            for user_id, u in items:
                if u["proc"].poll() is not None:
                    print(f"watcher: user {user_id} browser exited", flush=True)
                    with self.lock:
                        self.users.pop(user_id, None)
                    continue
                try:
                    raw = self._evaluate(u, SCAN_JS, timeout=10)
                    if not raw:
                        u["last_hash"] = None
                        # 诊断日志：每 30 秒报一次页面状态
                        if time.time() - u["last_diag"] > 30:
                            u["last_diag"] = time.time()
                            st = self._state(u)
                            print(f"watcher: user {user_id} diag title={st.get('title')} "
                                  f"url={st.get('url')} body={st.get('body','')[:120]!r}",
                                  flush=True)
                        continue
                    data = json.loads(raw)
                    h = hashlib.sha256(data["summary"].encode()).hexdigest()
                    if h != u["last_hash"]:
                        u["last_hash"] = h
                        print(f"watcher: user {user_id} approval captured: "
                              f"{data['summary'][:120]}", flush=True)
                        self.on_approval(user_id, data["summary"], data.get("short", "待批准"))
                except Exception as e:
                    print(f"watcher: scan user {user_id} error {e}", flush=True)
                    time.sleep(3)

    def decide(self, user_id, decision):
        with self.lock:
            u = self.users.get(user_id)
        if not u: return False, "no active session"
        try:
            clicked = self._evaluate(
                u, CLICK_JS % json.dumps("approve" if decision == "approve" else "reject"))
            if not clicked: return False, "approval button not found"
            for _ in range(10):
                time.sleep(0.5)
                if self._evaluate(u, GONE_JS):
                    u["last_hash"] = None
                    return True, "confirmed"
            return False, "clicked but card still present"
        except Exception as e:
            return False, str(e)
