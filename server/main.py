#!/usr/bin/env python3
"""Muse 流体云服务器版 API 原型：多用户、Cookie 加密、审批长轮询、后台管理。
仅标准库 + cryptography。生产部署前需接 watcher.py 的 CDP 监听。"""
import hashlib, hmac, json, os, queue, secrets, sqlite3, threading, time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import urlparse, parse_qs
from cryptography.fernet import Fernet

PORT = int(os.environ.get("PORT", "18310"))
ADMIN_TOKEN = os.environ.get("ADMIN_TOKEN", "")
INVITE_CODES = set(filter(None, os.environ.get("INVITE_CODES", "").split(",")))
ADMIN_INVITE_CODES = set(filter(None, os.environ.get("ADMIN_INVITE_CODES", "").split(",")))
_key = os.environ.get("COOKIE_ENCRYPTION_KEY", "")
FERNET = Fernet(_key.encode()) if _key else None
DB = os.path.join(os.path.dirname(__file__), "data.db")
_lock = threading.Lock()
_approvals = {}   # user_id -> [approval dict]（长轮询兜底）
_waiters = {}     # user_id -> threading.Event
_subscribers = {} # user_id -> set[queue.Queue]（SSE 长连接）
_events = {}      # user_id -> [approval dict] 最近事件，供断线重连补发
_seq = {}         # user_id -> 最新事件序号

def _on_approval(user_id, summary, short):
    with _lock:
        seq = _seq.get(user_id, 0) + 1
        _seq[user_id] = seq
        item = {"id": secrets.token_hex(6), "seq": seq, "summary": summary,
                "short": short, "ts": time.time()}
        _approvals.setdefault(user_id, []).append(item)
        hist = _events.setdefault(user_id, [])
        hist.append(item); del hist[:-50]
        subs = list(_subscribers.get(user_id, ()))
    for q in subs:
        try: q.put_nowait(item)
        except queue.Full: pass
    ev = _waiters.get(user_id)
    if ev: ev.set()
    return item

try:
    from watcher import Watcher
    WATCHER = Watcher(_on_approval)
except Exception as _e:
    print("watcher unavailable:", _e); WATCHER = None

def db():
    c = sqlite3.connect(DB, timeout=10); c.row_factory = sqlite3.Row
    c.execute("PRAGMA journal_mode=WAL")
    c.execute("PRAGMA busy_timeout=10000")
    c.execute("PRAGMA synchronous=NORMAL")
    c.execute("""CREATE TABLE IF NOT EXISTS users(
        id INTEGER PRIMARY KEY, name TEXT UNIQUE, pass_hash TEXT, api_key_hash TEXT,
        cookie_enc BLOB, created_at REAL, last_login REAL, last_seen REAL,
        approval_count INTEGER DEFAULT 0, role TEXT DEFAULT 'user')""")
    cols = [r[1] for r in c.execute("PRAGMA table_info(users)")]
    if "role" not in cols:
        c.execute("ALTER TABLE users ADD COLUMN role TEXT DEFAULT 'user'")
    if "session_active" not in cols:
        c.execute("ALTER TABLE users ADD COLUMN session_active INTEGER DEFAULT 0")
    return c

def hash_secret(s): return hashlib.sha256(s.encode()).hexdigest()
def hash_pass(p, salt=None):
    salt = salt or secrets.token_hex(8)
    return salt + "$" + hashlib.pbkdf2_hmac("sha256", p.encode(), salt.encode(), 120000).hex()

class H(BaseHTTPRequestHandler):
    def log_message(self, *a): pass
    def send_json(self, code, obj):
        body = json.dumps(obj, ensure_ascii=False).encode()
        self.send_response(code); self.send_header("Content-Type", "application/json; charset=utf-8")
        self.send_header("Content-Length", str(len(body))); self.end_headers(); self.wfile.write(body)
    def body_json(self):
        n = int(self.headers.get("Content-Length", 0))
        return json.loads(self.rfile.read(n) or b"{}")
    def auth_user(self):
        key = self.headers.get("X-API-Key", "")
        if not key: return None
        c = db(); row = c.execute("SELECT * FROM users WHERE api_key_hash=?", (hash_secret(key),)).fetchone(); c.close()
        return row
    def do_GET(self):
        u = urlparse(self.path)
        if u.path == "/api/health": return self.send_json(200, {"ok": True})
        if u.path in ("/", "/index.html"): return self.site_page()
        if u.path == "/admin": return self.admin_page()
        if u.path == "/api/admin/users":
            token_ok = bool(ADMIN_TOKEN) and hmac.compare_digest(self.headers.get("X-Admin-Token",""), ADMIN_TOKEN)
            caller = self.auth_user()
            role_ok = bool(caller) and (caller["role"] or "user") == "admin"
            if not token_ok and not role_ok:
                return self.send_json(403, {"error": "forbidden"})
            c = db(); rows = c.execute("SELECT id,name,role,created_at,last_login,last_seen,approval_count,(cookie_enc IS NOT NULL OR session_active=1) AS has_session FROM users").fetchall(); c.close()
            now = time.time()
            return self.send_json(200, {"users": [dict(r, has_session=bool(r["has_session"]),
                muse_logged_in=bool(r["has_session"]),
                online=bool(r["last_seen"] and now-r["last_seen"]<90)) for r in rows]})
        if u.path == "/api/me":
            user = self.auth_user()
            if not user: return self.send_json(401, {"error": "unauthorized"})
            return self.send_json(200, {"name": user["name"], "role": user["role"] or "user",
                                        "has_session": bool(user["cookie_enc"] is not None or user["session_active"]),
                                        "muse_logged_in": bool(user["cookie_enc"] is not None or user["session_active"])})
        if u.path == "/api/approvals/stream":
            user = self.auth_user()
            if not user: return self.send_json(401, {"error": "unauthorized"})
            return self.sse_stream(user, u)
        if u.path == "/api/approvals/poll":
            user = self.auth_user()
            if not user: return self.send_json(401, {"error": "unauthorized"})
            c = db(); c.execute("UPDATE users SET last_seen=? WHERE id=?", (time.time(), user["id"])); c.commit(); c.close()
            ev = _waiters.setdefault(user["id"], threading.Event())
            ev.wait(timeout=25); ev.clear()
            with _lock: items = _approvals.pop(user["id"], [])
            return self.send_json(200, {"approvals": items})
        return self.send_json(404, {"error": "not found"})
    def sse_stream(self, user, u):
        """SSE 长连接推送：心跳保活、Last-Event-ID/?since= 断线补发。"""
        uid = user["id"]
        try: since = int(self.headers.get("Last-Event-ID") or
                         parse_qs(u.query).get("since", ["0"])[0])
        except ValueError: since = 0
        q = queue.Queue(maxsize=100)
        with _lock:
            _subscribers.setdefault(uid, set()).add(q)
            replay = [e for e in _events.get(uid, []) if e["seq"] > since]
        self.send_response(200)
        self.send_header("Content-Type", "text/event-stream; charset=utf-8")
        self.send_header("Cache-Control", "no-cache")
        self.send_header("X-Accel-Buffering", "no")
        self.end_headers()
        def send(data):
            self.wfile.write(data.encode()); self.wfile.flush()
        try:
            send("retry: 3000\n\n")
            send(f"event: hello\ndata: {json.dumps({'seq': _seq.get(uid, 0)}, ensure_ascii=False)}\n\n")
            for e in replay:
                send(f"id: {e['seq']}\nevent: approval\ndata: {json.dumps(e, ensure_ascii=False)}\n\n")
            last_seen_touch = 0
            while True:
                try:
                    e = q.get(timeout=15)
                    send(f"id: {e['seq']}\nevent: approval\ndata: {json.dumps(e, ensure_ascii=False)}\n\n")
                except queue.Empty:
                    send(": heartbeat\n\n")
                if time.time() - last_seen_touch > 30:
                    last_seen_touch = time.time()
                    c = db(); c.execute("UPDATE users SET last_seen=? WHERE id=?",
                                        (last_seen_touch, uid)); c.commit(); c.close()
        except (BrokenPipeError, ConnectionResetError, OSError):
            pass
        finally:
            with _lock:
                subs = _subscribers.get(uid, set()); subs.discard(q)
                if not subs: _subscribers.pop(uid, None)
    def do_POST(self):
        u = urlparse(self.path); data = self.body_json()
        if u.path == "/api/register":
            invite = data.get("invite", "")
            if invite in ADMIN_INVITE_CODES: role = "admin"
            elif invite in INVITE_CODES or not (INVITE_CODES or ADMIN_INVITE_CODES): role = "user"
            else: return self.send_json(403, {"error": "invite required"})
            name, pw = data.get("name","").strip(), data.get("password","")
            if len(name) < 2 or len(pw) < 8: return self.send_json(400, {"error": "name/password too short"})
            api_key = secrets.token_urlsafe(32)
            try:
                c = db(); c.execute("INSERT INTO users(name,pass_hash,api_key_hash,created_at,role) VALUES(?,?,?,?,?)",
                    (name, hash_pass(pw), hash_secret(api_key), time.time(), role)); c.commit(); c.close()
            except sqlite3.IntegrityError: return self.send_json(409, {"error": "name taken"})
            return self.send_json(200, {"api_key": api_key, "role": role, "name": name})
        if u.path == "/api/login":
            c = db(); row = c.execute("SELECT * FROM users WHERE name=?", (data.get("name",""),)).fetchone()
            if not row: c.close(); return self.send_json(401, {"error": "bad credentials"})
            salt = row["pass_hash"].split("$")[0]
            if not hmac.compare_digest(hash_pass(data.get("password",""), salt), row["pass_hash"]):
                c.close(); return self.send_json(401, {"error": "bad credentials"})
            api_key = secrets.token_urlsafe(32)
            c.execute("UPDATE users SET api_key_hash=?,last_login=?,last_seen=? WHERE id=?",
                      (hash_secret(api_key), time.time(), time.time(), row["id"])); c.commit(); c.close()
            return self.send_json(200, {"api_key": api_key, "role": row["role"] or "user", "name": row["name"]})
        user = self.auth_user()
        if not user: return self.send_json(401, {"error": "unauthorized"})
        if u.path == "/api/session/login/start":
            if not WATCHER: return self.send_json(500, {"error": "watcher unavailable"})
            try: st = WATCHER.login_start(user["id"])
            except Exception as e: return self.send_json(500, {"error": str(e)})
            return self.send_json(200, {"ok": True, "state": "identity",
                                        "title": st.get("title"), "inputs": st.get("inputs"),
                                        "buttons": st.get("buttons")})
        if u.path == "/api/session/login/identity":
            if not WATCHER: return self.send_json(500, {"error": "watcher unavailable"})
            identity = (data.get("identity") or "").strip()
            if not identity: return self.send_json(400, {"error": "identity required"})
            try: st = WATCHER.login_identity(user["id"], identity)
            except Exception as e: return self.send_json(500, {"error": str(e)})
            return self.send_json(200, {"ok": True, "state": "code",
                                        "title": st.get("title"), "inputs": st.get("inputs"),
                                        "body": (st.get("body") or "")[:200]})
        if u.path == "/api/session/login/code":
            if not WATCHER: return self.send_json(500, {"error": "watcher unavailable"})
            code = (data.get("code") or "").strip()
            if not code: return self.send_json(400, {"error": "code required"})
            try: ok, st = WATCHER.login_code(user["id"], code)
            except Exception as e: return self.send_json(500, {"error": str(e)})
            if ok:
                c = db(); c.execute("UPDATE users SET session_active=1,last_login=? WHERE id=?",
                                     (time.time(), user["id"])); c.commit(); c.close()
            return self.send_json(200 if ok else 409,
                                  {"ok": ok, "state": "done" if ok else "failed",
                                   "title": st.get("title"), "body": (st.get("body") or "")[:200]})
        if u.path == "/api/session/cookie":
            if not FERNET: return self.send_json(500, {"error": "encryption key not configured"})
            cookie = data.get("cookie","")
            if not cookie: return self.send_json(400, {"error": "empty cookie"})
            c = db(); c.execute("UPDATE users SET cookie_enc=?,last_login=? WHERE id=?",
                                 (FERNET.encrypt(cookie.encode()), time.time(), user["id"])); c.commit(); c.close()
            note = "cookie encrypted at rest"
            if WATCHER:
                try: WATCHER.attach(user["id"], cookie); note = "watcher attached"
                except Exception as e: return self.send_json(500, {"error": f"watcher attach failed: {e}"})
            return self.send_json(200, {"ok": True, "note": note, "has_session": True, "muse_logged_in": True})
        if u.path == "/api/session/logout":
            c = db(); c.execute("UPDATE users SET cookie_enc=NULL,session_active=0 WHERE id=?", (user["id"],)); c.commit(); c.close()
            with _lock: _approvals.pop(user["id"], None)
            if WATCHER: WATCHER.detach(user["id"], wipe_profile=True)
            return self.send_json(200, {"ok": True, "note": "server session deleted"})
        if u.path == "/api/approvals/decide":
            decision = data.get("decision")
            if decision not in ("approve", "reject"):
                return self.send_json(400, {"error": "decision must be approve/reject"})
            if not WATCHER: return self.send_json(500, {"error": "watcher unavailable"})
            ok, note = WATCHER.decide(user["id"], decision)
            if ok:
                c = db(); c.execute("UPDATE users SET approval_count=approval_count+1 WHERE id=?", (user["id"],)); c.commit(); c.close()
            return self.send_json(200 if ok else 409, {"ok": ok, "id": data.get("id"),
                                                       "decision": decision, "note": note})
        return self.send_json(404, {"error": "not found"})
    def site_page(self):
        p = os.path.join(os.path.dirname(__file__), "..", "web", "index.html")
        try: html = open(p, "rb").read()
        except OSError: return self.send_json(404, {"error": "site not found"})
        self.send_response(200); self.send_header("Content-Type", "text/html; charset=utf-8")
        self.send_header("Content-Length", str(len(html))); self.end_headers(); self.wfile.write(html)
    def admin_page(self):
        html = ADMIN_HTML.encode()
        self.send_response(200); self.send_header("Content-Type", "text/html; charset=utf-8")
        self.send_header("Content-Length", str(len(html))); self.end_headers(); self.wfile.write(html)

ADMIN_HTML = """<!doctype html><html lang=zh><meta charset=utf-8>
<meta name=viewport content="width=device-width,initial-scale=1">
<title>Muse 流体云 · 后台</title>
<style>body{font-family:system-ui;background:#F2F3F5;margin:0;padding:20px;color:#1a1a18}
.card{background:#fff;border-radius:20px;padding:8px 16px;max-width:760px;margin:16px auto}
.row{display:flex;justify-content:space-between;padding:14px 0;border-bottom:.5px solid #E6E8EB}
.row:last-child{border:0}.dot{width:9px;height:9px;border-radius:50%;display:inline-block;margin-right:6px}
.on{background:#34C759}.off{background:#C7C7CC}input{padding:10px 14px;border:0;border-radius:999px;background:#fff}
button{padding:10px 18px;border:0;border-radius:999px;background:#0A59F7;color:#fff}</style>
<h2 style="max-width:760px;margin:auto">Muse 流体云 · 用户管理</h2>
<p style="max-width:760px;margin:8px auto;color:#666">只能查看用户与在线状态，无法查看任何用户 Cookie。</p>
<div style="max-width:760px;margin:auto"><input id=t type=password placeholder="Admin Token">
<button onclick="load()">查看</button></div><div class=card id=list>输入 Token 后查看</div>
<script>async function load(){const r=await fetch('/api/admin/users',{headers:{'X-Admin-Token':t.value}});
const d=await r.json();list.innerHTML=(d.users||[]).map(u=>`<div class=row><span><span class="dot ${u.online?'on':'off'}"></span>${u.name}</span>
<span>${u.has_session?'已登录 Muse':'未登录'} · 审批 ${u.approval_count} 次 · 最近 ${u.last_seen?new Date(u.last_seen*1000).toLocaleString():'-'}</span></div>`).join('')||'暂无用户'}</script></html>"""

def _reattach_all():
    if not WATCHER or not FERNET: return
    c = db(); rows = c.execute(
        "SELECT id,cookie_enc FROM users WHERE cookie_enc IS NOT NULL OR session_active=1").fetchall(); c.close()
    for r in rows:
        try:
            cookie = FERNET.decrypt(r["cookie_enc"]).decode() if r["cookie_enc"] else None
            WATCHER.attach(r["id"], cookie)
        except Exception as e: print(f"reattach user {r['id']} failed: {e}", flush=True)

if __name__ == "__main__":
    db().close()
    threading.Thread(target=_reattach_all, daemon=True).start()
    print(f"listening 127.0.0.1:{PORT}")
    ThreadingHTTPServer((os.environ.get("HOST","127.0.0.1"), PORT), H).serve_forever()
