#!/bin/sh
# Встановлення дашборда на Mi Box (Termux, без root). Запускати з теки репозиторію:
#   sh scripts/mibox/install.sh
# Панель Mi Box (порт 8080, ~/.mibox-panel) не чіпає. Повторний запуск безпечний.
set -e
DIR=$(cd "$(dirname "$0")/../.." && pwd)

command -v node >/dev/null 2>&1 || pkg install -y nodejs-lts
node -e 'process.exit(+process.versions.node.split(".")[0] >= 18 ? 0 : 1)' || { echo "STOP: потрібен Node.js 18+ (pkg upgrade nodejs-lts)"; exit 1; }

if [ ! -f "$DIR/.env" ]; then
  sed 's/^PORT=.*/PORT=8090/' "$DIR/.env.example" > "$DIR/.env"
  echo "Створено $DIR/.env (порт 8090). Впишіть у нього паролі й ключі: nano $DIR/.env"
fi
chmod 600 "$DIR/.env"

BOOT="$HOME/.termux/boot"
mkdir -p "$BOOT"
cat > "$BOOT/30-dim-dashboard" <<BOOTEOF
#!/data/data/com.termux/files/usr/bin/sh
termux-wake-lock
nohup sh "$DIR/scripts/mibox/run.sh" >/dev/null 2>&1 &
BOOTEOF
chmod 700 "$BOOT/30-dim-dashboard"

sh "$DIR/scripts/mibox/restart.sh"
