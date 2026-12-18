#!/usr/bin/env bash
set -Eeuo pipefail
umask 077
cd -- "$(dirname -- "${BASH_SOURCE[0]}")/.."
dir="${GC_BACKUP_DIR:-/var/backups/gullycricket}"
retention="${GC_BACKUP_RETENTION_DAYS:-14}"
[[ "$dir" = /* && "$retention" =~ ^[0-9]+$ && "$retention" -ge 2 ]] || { echo "Invalid backup configuration" >&2; exit 1; }
mkdir -p -- "$dir"
chmod 700 -- "$dir"
exec 9>"$dir/.backup.lock"
flock -n 9 || { echo "Backup already running" >&2; exit 1; }
stamp="$(date -u +%Y%m%dT%H%M%SZ)"
name="gc-$stamp.dump"
target="$dir/$name"
[[ ! -e "$target" && ! -e "$target.sha256" ]]
tmp="$(mktemp "$dir/.dump.XXXXXXXX")"
checksum="$(mktemp "$dir/.sha.XXXXXXXX")"
trap 'rm -f -- "$tmp" "$checksum"' EXIT
docker compose -f compose.yaml exec -T db pg_dump -U gullycricket -d gullycricket --format=custom --no-owner --no-privileges >"$tmp"
[[ -s "$tmp" ]]
docker compose -f compose.yaml exec -T db pg_restore --list <"$tmp" >/dev/null
digest="$(sha256sum "$tmp" | cut -d' ' -f1)"
printf '%s  %s\n' "$digest" "$name" >"$checksum"
mv -- "$tmp" "$target"
mv -- "$checksum" "$target.sha256"
# Prune only after a new archive has been validated and published.
while IFS= read -r -d '' archive; do
    [[ "$archive" != "$target" ]] || continue
    rm -f -- "$archive" "$archive.sha256"
done < <(find "$dir" -maxdepth 1 -type f -name 'gc-????????T??????Z.dump' -mtime "+$retention" -print0)
printf 'Backup created: %s\n' "$target"
