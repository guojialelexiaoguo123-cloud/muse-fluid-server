# Muse 流体云 · 服务器版（多用户）

Muse 在后台要审批时，不用打开 Muse，直接在 ColorOS 流体云胶囊上批准 / 拒绝。

与本地版不同：服务器版由**服务器常驻登录监听 muse.ai**，手机 App 只跟服务器 API 交互。
手机不需要梯子，进程不被 ColorOS 冻结，审批秒推。支持多用户，可分享给朋友一起用，
也可以一键部署到你自己的服务器。

## 网站

部署后服务器根路径就是介绍网站（源码在 [`web/index.html`](web/index.html)，COUI 风格、
跟随深浅色）：项目介绍、部署说明、使用步骤，以及后台管理入口。

- `/` 介绍页
- `/admin` 后台管理（输管理员令牌看用户列表 / 在线状态 / 登录时间 / 审批计数）
- `/api/health` 健康检查

## 功能

- **多用户**：邀请码注册，每用户独立账号、API Key、浏览器会话隔离
- **管理员邀请码**：用管理员邀请码注册的账号，App 内会出现内置管理后台
  （用户列表 / 在线状态，仍看不到 Cookie）；普通邀请码注册不显示
- **隐私**：Muse Cookie 以 Fernet 加密存储，密钥只放服务器环境变量；
  后台**不能查看或导出任何用户 Cookie**；不存 Muse 密码
  （用户在 App 内 WebView 登录后一键上传会话）
- **取消登录**：用户一键注销，服务器立即删除其加密 Cookie 并关闭会话
- **不是代理**：服务器自己登录监听审批，App 只调自有 API，不转发用户流量
- **App**：COUI 风格，填服务器地址即可用，支持自建服务器；与本地版可共存

## 一键部署到自己的服务器

需要一台能直连 muse.ai 的服务器（2G 内存起，建议 4G+；每在线用户约 +80–150MB，
默认上限 12 人）。

```bash
git clone https://github.com/guojialelexiaoguo123-cloud/muse-fluid-server.git
cd muse-fluid-server
sudo DOMAIN=muse.example.com ./deploy.sh
```

脚本自动：装依赖（含 Chromium）→ 拷贝到 `/opt/muse-fluid-server` → 生成加密密钥 / 管理员令牌 /
1 个管理员邀请码 + 4 个普通邀请码（写入 `server/.env`，权限 600）→ 写 systemd 服务（MemoryMax 3G）→ 健康检查，
并打印 Caddy / Nginx 反代配置示例。把域名 A 记录指到服务器、反代配置加进 Caddyfile
reload 后，打开 `https://你的域名` 就是介绍页，`/admin` 进后台。

可选环境变量：`DOMAIN`、`PORT`（默认 18310）、`APP_DIR`（默认 /opt/muse-fluid-server）。

## 手动运行（开发）

```bash
cd server
pip install cryptography
cp .env.example .env   # 填 ADMIN_TOKEN、COOKIE_ENCRYPTION_KEY、INVITE_CODES
set -a; . ./.env; python3 main.py   # 默认 127.0.0.1:18310
```

## 架构

- `server/main.py`：API 服务（标准库 HTTP + SQLite + cryptography）——注册 / 登录发
  API Key、Cookie 加密上传、取消登录、审批 SSE 长连接推送（长轮询兜底）、后台管理、介绍网站
- `server/watcher.py`：无头 Chromium（CDP）每用户一个隔离 context 监听审批卡，
  抓到摘要推入队列；批准指令注入点击并确认卡片消失
- `web/index.html`：介绍网站
- `app/`：Android 客户端源码（COUI 风格，独立包名与签名，`app/build.sh` 手工构建）
- `docs/ARCHITECTURE.md`：架构、安全与内存实测

## 安全说明

- Cookie 加密存储，密钥与数据分离，不进仓库
- API Key 随机生成、只存 SHA-256 哈希
- 后台令牌鉴权，无 Cookie 展示 / 导出接口
- 取消登录立即删会话；邀请码控制注册
