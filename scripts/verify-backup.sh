#!/usr/bin/env bash
set -Eeuo pipefail
umask 077
[[ $# -eq 1 ]] || { echo "Usage: bash scripts/verify-backup.sh /absolute/path/to/backup.dump" >&2; exit 2; }
archive="$(realpath -- "$1")"
[[ -f "$archive" && -f "$archive.sha256" ]]
read -r expected _ < "$archive.sha256"
[[ "$expected" =~ ^[a-f0-9]{64}$ ]]
actual="$(sha256sum "$archive" | cut -d' ' -f1)"
[[ "$actual" == "$expected" ]] || { echo "Backup checksum mismatch" >&2; exit 1; }
# Isolated disposable server. No published ports, no network, no production volume.
name="gc-restore-check-$(date +%s)-$$"
cleanup(){ docker rm -fv "$name" >/dev/null 2>&1 || true; }
trap cleanup EXIT
docker run -d --name "$name" --network none -e POSTGRES_HOST_AUTH_METHOD=trust -e POSTGRES_USER=gullycricket -e POSTGRES_DB=gullycricket postgres:17-alpine >/dev/null
ready=0
for ((i=0;i<60;i++)); do
    if docker exec "$name" pg_isready -h 127.0.0.1 -U gullycricket -d gullycricket >/dev/null 2>&1; then ready=1; break; fi
    sleep 2
done
[[ "$ready" == 1 ]] || { echo "Restore test database did not start" >&2; exit 1; }
docker exec -i "$name" pg_restore -U gullycricket -d gullycricket --exit-on-error --no-owner --no-privileges <"$archive"
docker exec "$name" psql -X -v ON_ERROR_STOP=1 -U gullycricket -d gullycricket -c "SELECT count(*) AS successful_migrations FROM flyway_schema_history WHERE success; SELECT count(*) AS accounts FROM users; SELECT count(*) AS matches FROM matches; SELECT count(*) AS photos FROM resource_photos;"
echo "Isolated backup restoration passed."
