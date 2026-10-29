#!/usr/bin/env bash
set -euo pipefail
umask 077
cd "$(dirname "$0")/../.."
if [[ $# -ne 2 || "$2" != "--empty-target" ]]; then
  echo "Usage: $0 BACKUP_DIRECTORY --empty-target (only restores an empty installation)" >&2; exit 1
fi
if [[ "$(docker compose run --rm --no-deps -T --entrypoint printenv lightbox LIGHTBOX_STORAGE_TYPE | tr -d '\r')" != "local" ]]; then
  echo 'Restore requires LIGHTBOX_STORAGE_TYPE=local' >&2; exit 1
fi
backup_dir="$(cd "$1" && pwd)"
(cd "$backup_dir" && sha256sum -c SHA256SUMS)
grep -qx 'storage=local' "$backup_dir/manifest.txt"
docker compose up -d mysql redis
# Wait for the normal database health check, at most 120 seconds.
for attempt in $(seq 1 60); do
  if docker compose exec -T mysql sh -c 'MYSQL_PWD="$MYSQL_PASSWORD" mysqladmin -u"$MYSQL_USER" ping --silent' >/dev/null 2>&1; then break; fi
  if [[ "$attempt" -eq 60 ]]; then echo 'MySQL did not become ready' >&2; exit 1; fi
  sleep 2
done
docker compose stop lightbox
rows="$(docker compose exec -T mysql sh -c 'MYSQL_PWD="$MYSQL_PASSWORD" mysql -N -u"$MYSQL_USER" "$MYSQL_DATABASE" -e "SELECT (SELECT COUNT(*) FROM note)+(SELECT COUNT(*) FROM user)"' | tr -d '\r')"
if [[ "$rows" != "0" ]]; then echo 'Restore refused: target has existing users or notes' >&2; exit 1; fi
if docker compose run --rm --no-deps -T --user root --entrypoint sh lightbox -c 'test -n "$(find /app/uploads -type f -print -quit)"'; then
  echo 'Restore refused: target has image files' >&2; exit 1
fi
# Both archives are locally created and verified. No deletion of existing files occurs.
docker compose exec -T mysql sh -c 'MYSQL_PWD="$MYSQL_PASSWORD" exec mysql -u"$MYSQL_USER" "$MYSQL_DATABASE"' < "$backup_dir/database.sql"
docker compose run --rm --no-deps -T --user root --entrypoint sh lightbox -c 'tar -xzf - -C /app/uploads && chown -R lightbox:lightbox /app/uploads' < "$backup_dir/uploads.tar.gz"
docker compose up -d lightbox
echo 'Restored. Verify login, images, histories and shares; use the index rebuild endpoint to restore derived vectors.'
