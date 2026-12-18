#!/usr/bin/env bash
set -Eeuo pipefail
umask 077
cd -- "$(dirname -- "${BASH_SOURCE[0]}")/.."
dir="${GC_BACKUP_DIR:-/var/backups/gullycricket}"
[[ "$dir" = /* && -d "$dir" ]]
exec 9>"$dir/.backup.lock"
flock -n 9 || { echo "Backup is running; retry verification" >&2; exit 1; }
shopt -s nullglob
archives=("$dir"/gc-????????T??????Z.dump)
[[ "${#archives[@]}" -gt 0 ]] || { echo "No backup found" >&2; exit 1; }
# Names are UTC timestamps, hence lexicographic order is chronological.
latest="${archives[${#archives[@]}-1]}"
bash scripts/verify-backup.sh "$latest"
