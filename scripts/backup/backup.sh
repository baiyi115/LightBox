#!/usr/bin/env bash
set -euo pipefail
umask 077
cd "$(dirname "$0")/../.."
command -v docker >/dev/null
command -v sha256sum >/dev/null
if [[ "$(docker compose exec -T lightbox printenv LIGHTBOX_STORAGE_TYPE | tr -d '\r')" != "local" ]]; then
  echo "This backup supports local storage only. Back up your external MinIO bucket separately." >&2; exit 1
fi
backup_dir="${1:-backups/$(date -u +%Y%m%dT%H%M%SZ)}"
mkdir -p "$(dirname "$backup_dir")"
mkdir "$backup_dir" # Refuse to overwrite an existing backup.
backup_dir="$(cd "$backup_dir" && pwd)"
# A short maintenance window makes DB and image files a consistent pair.
trap 'docker compose start lightbox >/dev/null' EXIT
docker compose stop lightbox
docker compose exec -T mysql sh -c 'MYSQL_PWD="$MYSQL_PASSWORD" exec mysqldump -u"$MYSQL_USER" --single-transaction --no-tablespaces --set-gtid-purged=OFF "$MYSQL_DATABASE"' > "$backup_dir/database.sql"
docker compose run --rm --no-deps -T --user root --entrypoint tar lightbox -C /app/uploads -czf - . > "$backup_dir/uploads.tar.gz"
printf 'git_revision=%s\ncreated_utc=%s\nstorage=local\n' "$(git rev-parse HEAD)" "$(date -u +%FT%TZ)" > "$backup_dir/manifest.txt"
(cd "$backup_dir" && sha256sum database.sql uploads.tar.gz manifest.txt > SHA256SUMS)
echo "Backup complete: $backup_dir"
