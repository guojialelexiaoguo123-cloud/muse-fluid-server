# Android 客户端（服务器版）

独立新 App，包名 `cyou.guojiale.musefluid.server`，新签名（keystore 在工程目录，不进仓库）。
COUI 风格：浅灰底 #F2F3F5、白卡片圆角 20dp、分组列表、胶囊按钮、跟随深浅色。

功能：填服务器地址 → 注册/登录（邀请码）→ WebView 登录 muse.ai 一键上传 Cookie →
前台服务长轮询审批 → 流体云胶囊批准/拒绝 → 取消登录（删服务器会话）。
本地版 App 不受影响，两者可共存。
