#!/bin/sh
# Перезапуск (після зміни .env чи оновлення) і перевірка, що сервер відповідає.
DIR=$(cd "$(dirname "$0")/../.." && pwd)
DATA="$DIR/data"
PORT=$(sed -n 's/^PORT=\([0-9]*\).*/\1/p' "$DIR/.env" | tail -n 1)
if [ "${PORT:-8080}" = 8080 ] && [ -d "$HOME/.mibox-panel" ]; then
  echo "STOP: порт 8080 зайнятий панеллю Mi Box — впишіть PORT=8090 у $DIR/.env"
  exit 1
fi
command -v termux-wake-lock >/dev/null 2>&1 && termux-wake-lock
if [ -s "$DATA/run.pid" ] && grep -q "run.sh" "/proc/$(cat "$DATA/run.pid")/cmdline" 2>/dev/null; then
  kill "$(cat "$DATA/run.pid")"
  sleep 2
fi
rm -f "$DATA/run.pid"
nohup sh "$DIR/scripts/mibox/run.sh" >/dev/null 2>&1 &
i=0
while [ $i -lt 20 ]; do
  sleep 1
  # відповідати має саме наш процес, а не хтось інший на цьому порту
  if kill -0 "$(cat "$DATA/server.pid" 2>/dev/null)" 2>/dev/null && node -e 'fetch("http://127.0.0.1:"+process.argv[1]+"/index.html").then(r=>process.exit(r.ok?0:1),()=>process.exit(1))' "${PORT:-8080}"; then
    echo "DASHBOARD_OK: http://<адреса Mi Box>:${PORT:-8080}"
    exit 0
  fi
  i=$((i+1))
done
echo "STOP: сервер не відповідає, журнал: $DATA/server.log"
tail -n 15 "$DATA/server.log" 2>/dev/null
exit 1
