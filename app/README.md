# Android 客户端（服务器版）

独立新 App，包名 `cyou.guojiale.musefluid.server`，新签名（keystore 在工程目录，不进仓库）。
COUI 风格：浅灰底 #F2F3F5、白卡片圆角 20dp、分组列表、胶囊按钮、跟随深浅色。
纯 Java 无第三方库，`./build.sh` 手工构建（aapt2 + javac + d8 + apksigner）。

功能：服务器地址（默认 https://muse.guojiale.cyou，可改）→ 注册/登录（邀请码）→
WebView 登录 muse.ai 一键上传 Cookie → 前台服务长轮询审批 → 流体云胶囊批准/拒绝 →
取消登录（删服务器会话）。更新检查走
https://blog.guojiale.cyou/downloads/muse-fluid-server-latest.json。

**管理后台**：用管理员邀请码注册后，App 内出现「管理后台（管理员）」卡片，
可看用户列表/在线状态/审批计数（看不到 Cookie）；普通邀请码注册不显示。
本地版 App 不受影响，两者可共存。
