#!/usr/bin/env python3
"""无头 Chromium 监听：单浏览器、每用户一个隔离 BrowserContext（Cookie 隔离）。
通过 CDP 周期扫描 muse.ai 审批卡，抓到摘要回调 on_approval(user_id, summary, short)；
decide(user_id, decision) 注入点击批准/拒绝并确认卡片消失。
纯标准库：内置最小 WebSocket 客户端连 CDP，不依赖第三方包。"""
import base64, hashlib, json, os, socket, struct, subprocess, threading, time, urllib.request, urllib.parse

CHROMIUM = os.environ.get("CHROMIUM", "chromium")
DEBUG_PORT = int(os.environ.get("CDP_PORT", "19222"))
PROFILE = os.environ.get("CHROME_PROFILE", "/tmp/muse-fluid-chrome")
MAX_USERS = int(os.environ.get("MAX_ONLINE_USERS", "12"))

SCAN_JS = r"""
(() => {
  const btn = document.querySelector('[data-hatch-approval-primary-action="true"]');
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
  if (decision === 'approve') el = document.querySelector('[data-hatch-approval-primary-action="true"]');
  else el = [...document.querySelectorAll('button')].find(b => (b.innerText||'').trim() === '拒绝')
        || document.querySelector('[data-pel-click="chat_inline_approval_decision"]');
  if (!el) return false;
  el.click(); return true;
})(%s)
"""
GONE_JS = "document.querySelector('[data-hatch-approval-primary-action=\"true\"]') === null"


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
            if op == 9:  # ping -> pong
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
        self.cdp = None
        self.proc = None
        self.users = {}          # user_id -> {context_id, target_id, session_id, last_hash}
        self.lock = threading.Lock()
        self._scan_started = False

    def _ensure_browser(self):
        if self.cdp: return
        try:
            with urllib.request.urlopen(f"http://127.0.0.1:{DEBUG_PORT}/json/version", timeout=2) as r:
                version = json.load(r)
        except Exception:
            self.proc = subprocess.Popen(
                [CHROMIUM, "--headless=new", "--no-sandbox", "--disable-gpu",
                 "--disable-dev-shm-usage", "--disable-extensions", "--mute-audio",
                 f"--remote-debugging-port={DEBUG_PORT}", f"--user-data-dir={PROFILE}",
                 "about:blank"], stdout=open("/tmp/muse-fluid-chrome.log", "ab"),
                stderr=subprocess.STDOUT)
            deadline = time.time() + 30
            version = None
            while time.time() < deadline:
                try:
                    with urllib.request.urlopen(f"http://127.0.0.1:{DEBUG_PORT}/json/version", timeout=2) as r:
                        version = json.load(r); break
                except Exception:
                    time.sleep(0.5)
            if not version: raise RuntimeError("chromium did not start")
        self.cdp = CDP(version["webSocketDebuggerUrl"])
        if not self._scan_started:
            self._scan_started = True
            threading.Thread(target=self._scan_loop, daemon=True).start()

    def attach(self, user_id, cookie_header):
        try:
            self._attach_once(user_id, cookie_header)
        except Exception as e:
            print(f"watcher: attach retry after {e}", flush=True)
            with self.lock:
                self.users.clear()
                if self.cdp:
                    self.cdp.ws.close(); self.cdp = None
                if self.proc:
                    self.proc.terminate(); self.proc = None
            import time as _t; _t.sleep(1)
            self._attach_once(user_id, cookie_header)

    def _attach_once(self, user_id, cookie_header):
        with self.lock:
            if user_id not in self.users and len(self.users) >= MAX_USERS:
                raise RuntimeError(f"online user limit {MAX_USERS} reached")
            self._ensure_browser()
            self._detach_locked(user_id)
            ctx = self.cdp.call("Target.createBrowserContext")["browserContextId"]
            target = self.cdp.call("Target.createTarget",
                                   {"url": "about:blank", "browserContextId": ctx})["targetId"]
            session = self.cdp.call("Target.attachToTarget",
                                    {"targetId": target, "flatten": True})["sessionId"]
            self.cdp.call("Network.enable", session_id=session)
            cookies = parse_cookies(cookie_header)
            if cookies:
                self.cdp.call("Network.setCookies", {"cookies": cookies}, session_id=session)
            self.cdp.call("Page.enable", session_id=session)
            self.cdp.call("Page.navigate", {"url": "https://muse.ai/"}, session_id=session)
            self.users[user_id] = {"context_id": ctx, "target_id": target,
                                   "session_id": session, "last_hash": None}
        print(f"watcher: user {user_id} attached ({len(cookies)} cookies)", flush=True)

    def _detach_locked(self, user_id):
        u = self.users.pop(user_id, None)
        if u and self.cdp:
            try: self.cdp.call("Target.disposeBrowserContext",
                               {"browserContextId": u["context_id"]}, timeout=5)
            except Exception: pass

    def detach(self, user_id):
        with self.lock:
            self._detach_locked(user_id)

    def _evaluate(self, session_id, js):
        r = self.cdp.call("Runtime.evaluate",
                          {"expression": js, "returnByValue": True}, session_id=session_id)
        return r.get("result", {}).get("value")

    def _scan_loop(self):
        while True:
            time.sleep(2)
            with self.lock:
                items = list(self.users.items())
            for user_id, u in items:
                try:
                    raw = self._evaluate(u["session_id"], SCAN_JS)
                    if not raw:
                        u["last_hash"] = None
                        continue
                    data = json.loads(raw)
                    h = hashlib.sha256(data["summary"].encode()).hexdigest()
                    if h != u["last_hash"]:
                        u["last_hash"] = h
                        self.on_approval(user_id, data["summary"], data.get("short", "待批准"))
                except Exception as e:
                    print(f"watcher: scan user {user_id} error {e}", flush=True)
                    time.sleep(3)

    def decide(self, user_id, decision):
        with self.lock:
            u = self.users.get(user_id)
        if not u: return False, "no active session"
        try:
            clicked = self._evaluate(u["session_id"],
                                     CLICK_JS % json.dumps("approve" if decision == "approve" else "reject"))
            if not clicked: return False, "approval button not found"
            for _ in range(10):
                time.sleep(0.5)
                if self._evaluate(u["session_id"], GONE_JS):
                    u["last_hash"] = None
                    return True, "confirmed"
            return False, "clicked but card still present"
        except Exception as e:
            return False, str(e)
