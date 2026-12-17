#!/usr/bin/env bash
# Muse 流体云服务器版一键部署：sudo DOMAIN=muse.example.com ./deploy.sh
set -euo pipefail
DOMAIN="${DOMAIN:-}"; PORT="${PORT:-18310}"; APP_DIR="${APP_DIR:-/opt/muse-fluid-server}"
[ "$(id -u)" = 0 ] || { echo "请用 sudo 运行"; exit 1; }
SRC="$(cd "$(dirname "$0")" && pwd)"
echo "== 安装依赖 =="
if command -v apt-get >/dev/null; then apt-get update -qq; apt-get install -y -qq python3 python3-pip rsync curl chromium || apt-get install -y -qq python3 python3-pip rsync curl >/dev/null; fi
pip3 install -q --break-system-packages cryptography 2>/dev/null || pip3 install -q cryptography
echo "== 拷贝程序到 $APP_DIR =="
mkdir -p "$APP_DIR"; rsync -a --exclude .git --exclude '*.keystore' --exclude data.db "$SRC/" "$APP_DIR/"
if [ ! -f "$APP_DIR/server/.env" ]; then
  echo "== 生成密钥 =="
  KEY=$(python3 -c "from cryptography.fernet import Fernet;print(Fernet.generate_key().decode())")
  ADMIN=$(python3 -c "import secrets;print(secrets.token_urlsafe(24))")
  INVITE=$(python3 -c "import secrets,string;a='ABCDEFGHJKMNPQRSTUVWXYZ23456789';print(','.join('MUSE-'+''.join(secrets.choice(a) for _ in range(8)) for _ in range(4)))")
  ADMIN_INVITE=$(python3 -c "import secrets,string;a='ABCDEFGHJKMNPQRSTUVWXYZ23456789';print('ADMIN-'+''.join(secrets.choice(a) for _ in range(8)))")
  cat > "$APP_DIR/server/.env" <<EOF
ADMIN_TOKEN=$ADMIN
COOKIE_ENCRYPTION_KEY=$KEY
INVITE_CODES=$INVITE
ADMIN_INVITE_CODES=$ADMIN_INVITE
PORT=$PORT
MAX_ONLINE_USERS=12
EOF
  chmod 600 "$APP_DIR/server/.env"
  echo "管理员令牌: $ADMIN"; echo "管理员邀请码: $ADMIN_INVITE"; echo "普通邀请码: $INVITE"; echo "（已写入 $APP_DIR/server/.env，请妥善保存）"
fi
echo "== systemd 服务 =="
cat > /etc/systemd/system/muse-fluid.service <<EOF
[Unit]
Description=Muse Fluid Cloud server (multi-user)
After=network.target
[Service]
WorkingDirectory=$APP_DIR/server
EnvironmentFile=$APP_DIR/server/.env
ExecStart=/usr/bin/python3 $APP_DIR/server/main.py
Restart=always
MemoryMax=3G
[Install]
WantedBy=multi-user.target
EOF
systemctl daemon-reload; systemctl enable --now muse-fluid
sleep 2; curl -sf "http://127.0.0.1:$PORT/api/health" && echo " API OK"
if [ -n "$DOMAIN" ]; then
  echo "== Caddy 配置（把下面一段加入 Caddyfile 后 reload） =="
  echo "$DOMAIN { reverse_proxy 127.0.0.1:$PORT }"
  echo "# Nginx 示例: server { server_name $DOMAIN; location / { proxy_pass http://127.0.0.1:$PORT; proxy_read_timeout 60s; } }"
fi
echo "完成。介绍页: http://127.0.0.1:$PORT/  后台: /admin"
