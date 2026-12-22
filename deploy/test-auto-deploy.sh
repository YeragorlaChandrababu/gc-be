#!/bin/bash
set -Eeuo pipefail
source "$(dirname -- "${BASH_SOURCE[0]}")/gc-auto-deploy"
# Test using only disposable Git data and stubbed runtime checks. No Docker, root,
# network access, or server state required.
tmp=$(mktemp -d)
trap 'rm -rf -- "$tmp"' EXIT
git -C "$tmp" init -q
git -C "$tmp" config user.email ci@example.invalid
git -C "$tmp" config user.name CI
mkdir -p "$tmp/$migration_dir"
printf 'SELECT 1;\n' >"$tmp/$migration_dir/V1__initial.sql"
printf 'SELECT 2;\n' >"$tmp/$migration_dir/V2__next.sql"
git -C "$tmp" add .
git -C "$tmp" commit -qm initial
old=$(git -C "$tmp" rev-parse HEAD)
g=(git -C "$tmp")
assert() { "$@" || { echo "Expected success: $*" >&2; exit 1; }; }
reject() { if "$@"; then echo "Expected rejection: $*" >&2; exit 1; fi; }

assert routine_path src/main/kotlin/com/example/Service.kt
assert routine_path src/test/kotlin/com/example/ServiceTest.kt
assert routine_path docs/DEPLOYMENT.md
reject routine_path .github/workflows/ci.yml
reject routine_path compose.yaml
reject routine_path Dockerfile
reject routine_path deploy/gc-auto-deploy
reject routine_path scripts/backup.sh
reject routine_path src/main/resources/db/migration/V22__next.sql
reject routine_path docs/funnel-gateway.sh
assert valid_sha "$old"
reject valid_sha "${old:0:7}"
assert valid_digest "$registry@sha256:$(printf '%064d' 1)"
reject valid_digest "$registry:main"
reject valid_digest "other.example/be@sha256:$(printf '%064d' 1)"
assert approval_matches approve "$old" "$old"
reject approval_matches auto "$old" "$old"
reject approval_matches approve "$old" "$(printf '%040d' 0)"
reject approval_matches approve "${old:0:7}" "$old"

assert test "$(migration_versions "$old")" = $'1\n2'
printf 'SELECT 3;\n' >"$tmp/$migration_dir/V3__added.sql"
git -C "$tmp" add .
git -C "$tmp" commit -qm added
next=$(git -C "$tmp" rev-parse HEAD)
assert test "$(migration_versions "$next")" = $'1\n2\n3'
assert migration_history_safe $'1\n2' $'1\n2\n3'
reject migration_history_safe $'1\n3' $'1\n2\n3'
reject migration_history_safe $'1\n2' 1
printf 'SELECT 99;\n' >"$tmp/$migration_dir/V2__duplicate.sql"
git -C "$tmp" add .
git -C "$tmp" commit -qm duplicate
reject migration_versions HEAD

db_versions() { printf '%s\n' "$fake_db"; }
fake_db=$'1\n2\n3'
assert schema_matches "$fake_db"
reject schema_matches $'1\n2'
fake_db=$'1\n2\nFAILED'
reject schema_matches $'1\n2\n3'
fake_db=$'1\n2\n3'
image_id() { printf '%s\n' "sha256:expected"; }
running_id() { printf '%s\n' "$fake_image"; }
health_once() { [[ "$fake_health" == UP ]]; }
fake_image=sha256:expected
fake_health=UP
assert verify_runtime "$registry:sha-$next" "$fake_db"
fake_image=sha256:different
reject verify_runtime "$registry:sha-$next" "$fake_db"
fake_image=sha256:expected
fake_health=DOWN
reject verify_runtime "$registry:sha-$next" "$fake_db"
fake_health=UP
reject verify_runtime "$registry:sha-$next" $'1\n2'

state="$tmp/state"
mkdir -m 700 "$state"
record "REVIEW_REQUIRED $old -> $next"
record "REVIEW_REQUIRED $old -> $next"
assert test "$(wc -l <"$state/history.log")" -eq 1
atomic_write deployed-revision "$old"
assert test "$(cat "$state/deployed-revision")" = "$old"
echo "Deployment policy tests passed."
