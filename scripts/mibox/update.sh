#!/bin/sh
# Оновити дашборд з GitHub і перезапустити. .env і data/ лишаються.
set -e
DIR=$(cd "$(dirname "$0")/../.." && pwd)
git -C "$DIR" pull --ff-only
exec sh "$DIR/scripts/mibox/restart.sh"
