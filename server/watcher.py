#!/usr/bin/env python3
"""无头 Chromium 监听骨架：单浏览器多 context，每用户隔离 Cookie。
通过 CDP 注入 MutationObserver 盯审批按钮，抓到摘要回调 on_approval(user_id, summary)。
生产实现需补：context 创建/销毁、Cookie 注入、崩溃重启、内存上限与排队。"""
import json, subprocess, time, urllib.request

CHROMIUM = "chromium"
DEBUG_PORT = 19222
SCAN_JS = """
(() => {
  const btn = document.querySelector('[data-hatch-approval-primary-action="true"]');
  if (!btn) return null;
  let card = btn; for (let i=0;i<6 && card.parentElement;i++) card = card.parentElement;
  return (card.innerText || '').slice(0, 500);
})()
"""

def launch_browser(profile_dir="/tmp/muse-fluid-chrome"):
    return subprocess.Popen([CHROMIUM, "--headless=new", "--no-sandbox", "--disable-gpu",
        "--disable-dev-shm-usage", f"--remote-debugging-port={DEBUG_PORT}",
        f"--user-data-dir={profile_dir}", "about:blank"],
        stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)

def list_targets():
    with urllib.request.urlopen(f"http://127.0.0.1:{DEBUG_PORT}/json/list", timeout=5) as r:
        return json.load(r)

# TODO: 每用户 Target.createBrowserContext + Network.setCookies 注入解密后的 Cookie，
# 打开 https://muse.ai/ 后周期 Runtime.evaluate(SCAN_JS) 或注入 MutationObserver 回调；
# 批准指令 -> Runtime.evaluate 点击 [data-hatch-approval-primary-action] / 拒绝按钮，
# 轮询确认卡片消失后回执 App。
