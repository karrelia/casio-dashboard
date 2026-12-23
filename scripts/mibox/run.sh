#!/bin/sh
# Тримає сервер дашборда запущеним: перезапускає після збою чи оновлення. Журнал — data/server.log.
DIR=$(cd "$(dirname "$0")/../.." && pwd)
DATA="$DIR/data"
mkdir -p "$DATA"
# другий екземпляр не запускати
if [ -s "$DATA/run.pid" ] && kill -0 "$(cat "$DATA/run.pid")" 2>/dev/null &&
   grep -q "run.sh" "/proc/$(cat "$DATA/run.pid")/cmdline" 2>/dev/null; then
  exit 0
fi
echo $$ > "$DATA/run.pid"
trap 'kill "$(cat "$DATA/server.pid" 2>/dev/null)" 2>/dev/null; rm -f "$DATA/run.pid" "$DATA/server.pid"; exit 0' TERM INT
while true; do
  [ -f "$DATA/server.log" ] && [ "$(wc -c < "$DATA/server.log")" -gt 1000000 ] && mv "$DATA/server.log" "$DATA/server.log.1"
  node "$DIR/server.js" >> "$DATA/server.log" 2>&1 &
  echo $! > "$DATA/server.pid"
  wait $!
  echo "$(date '+%F %T') сервер зупинився, перезапуск через 10 с" >> "$DATA/server.log"
  sleep 10
done
