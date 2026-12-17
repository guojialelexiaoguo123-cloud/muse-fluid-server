# 架构方案

## 背景与约束
- Gary 香港服务器能直连 muse.ai（实测 200，约 0.5s）；提供商禁止代理/梯子用途，
  因此**不做反向代理转发用户流量**，而是服务器端服务自己登录监听，App 只调自有 API。
- 本地版 App（手机 WebView 监听）保持不动；服务器版是独立新 App、新签名。

## 可行性验证（2026-12-17，服务器实测）
- laya2048 已删除：内存 total 7.8Gi，available 约 6.0-6.2Gi，load 约 0.6。
- Chromium 156 已装；无头打开 muse.ai 登录页渲染正常（截图验证，手机号/邮箱+验证码登录）。
- 单 Chromium 实例（1 页面）进程 RSS 合计约 937MB（含共享页重复计数），
  实际独占约 400-500MB；每新增用户 context/page 约 +80-150MB。
- 估算：单浏览器多 context 模式下，10-15 个在线用户约占 1.5-2.5GB，8G 内存可承受；
  建议在线用户上限先设 12，超限排队/提示。

## 组件
1. API 服务（server/main.py）：注册（邀请码）、登录发 API Key、Cookie 上传（加密存）、
   取消登录（删 Cookie+关 context）、审批 SSE 长连接推送（长轮询兜底）、批准/拒绝回执、后台管理页。
2. 浏览器监听（server/watcher.py）：单 Chromium + CDP，每用户独立 context 注入 Cookie，
   MutationObserver 盯审批按钮（data-hatch-approval-primary-action），抓到摘要推入队列；
   收到批准指令注入点击并确认卡片消失。
3. App（app/）：COUI 风格；填服务器地址+账号登录；WebView 登录 muse.ai 后一键上传 Cookie；
   前台服务 SSE 长连接（心跳保活、断线重连、序号补发），审批到→Live Updates 通知→流体云胶囊；取消登录按钮。

## 登录方案评估
- A. App 内 WebView 登录后上传 Cookie（推荐）：不存密码，用户自己输验证码，
  Cookie 经 HTTPS 上传后加密存储。缺点：Cookie 过期需重新登录上传。
- B. 服务器无头浏览器走验证码流程：用户在 App 输手机号/邮箱+验证码，服务器代填。
  缺点：验证码经服务器、风控概率高。
- 选 A。

## 安全
- Cookie：Fernet(AES-128-CBC+HMAC) 加密，密钥只放服务器环境变量，不进仓库/数据库。
- 后台：ADMIN_TOKEN 鉴权，只展示用户名/在线/登录时间/审批计数，无 Cookie 展示与导出接口。
- API Key：随机 32 字节，只存 SHA-256 哈希；限流每用户每分钟 60 次。
- 取消登录：删除加密 Cookie、关闭 context、吊销推送通道，立即生效。

## 部署
systemd 服务 + Caddy 反代 https://blog.guojiale.cyou/muse-fluid/ → 127.0.0.1:18310，
MemoryMax 3G。App 内填服务器地址即可，支持自建服务器。
