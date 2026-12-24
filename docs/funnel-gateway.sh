#!/usr/bin/env bash
# Run as the regular server operator. Installs a loopback-only gateway.
# This does not enable Funnel or change existing Compose services.
set -euo pipefail
name=gc-public-gateway
image=nginx:stable-alpine
target=http://127.0.0.1:18084
dir=/etc/gc-deploy
conf="$dir/gc-public-nginx.conf"
tmp=$(mktemp)
trap 'rm -f "$tmp"' EXIT
mode=${1:-install}
case "$mode" in
    install|--update|--check|--print-config) ;;
    *) echo "Usage: bash $0 [--update|--check|--print-config]" >&2; exit 2 ;;
esac
cat > "$tmp" <<'NGINX'
worker_processes 1;
pid /tmp/nginx.pid;
error_log stderr crit;
events { worker_connections 1024; }
http {
    access_log off;
    server_tokens off;
    client_body_temp_path /tmp/body;
    proxy_temp_path /tmp/proxy;
    fastcgi_temp_path /tmp/fastcgi;
    uwsgi_temp_path /tmp/uwsgi;
    scgi_temp_path /tmp/scgi;
    # Exact verbs and paths from SecurityConfig. Backend still checks all permissions.
    map "$request_method:$uri" $allowed {
        default 0;
        ~^POST:/api/v1/organizations/[a-zA-Z0-9_-]+/directory-edits$ 1;
        ~^POST:/api/v1/organizations/[a-zA-Z0-9_-]+/changes$ 1;
        ~^DELETE:/api/v1/organizations/[a-zA-Z0-9_-]+/player-claims/[a-zA-Z0-9_-]+$ 1;
        ~^PUT:/api/v1/organizations/[a-zA-Z0-9_-]+/teams/[a-zA-Z0-9_-]+/roster/[a-zA-Z0-9_-]+$ 1;
        ~^PUT:/api/v1/organizations/[a-zA-Z0-9_-]+/teams/[a-zA-Z0-9_-]+/squads/[a-zA-Z0-9_-]+$ 1;
        ~^PUT:/api/v1/organizations/[a-zA-Z0-9_-]+/players/[a-zA-Z0-9_-]+$ 1;
        ~^POST:/api/v1/organizations/[a-zA-Z0-9_-]+/players/[a-zA-Z0-9_-]+/edit$ 1;
        ~^PUT:/api/v1/organizations/[a-zA-Z0-9_-]+/teams/[a-zA-Z0-9_-]+$ 1;
        ~^POST:/api/v1/organizations/[a-zA-Z0-9_-]+/teams/[a-zA-Z0-9_-]+/edit$ 1;
        ~^PUT:/api/v1/organizations/[a-zA-Z0-9_-]+/venues/[a-zA-Z0-9_-]+$ 1;
        ~^POST:/api/v1/organizations/[a-zA-Z0-9_-]+/venues/[a-zA-Z0-9_-]+/edit$ 1;
        ~^GET:/api/v1/organizations/[a-zA-Z0-9_-]+/venues/[a-zA-Z0-9_-]+/photo$ 1;
        ~^PUT:/api/v1/organizations/[a-zA-Z0-9_-]+/venues/[a-zA-Z0-9_-]+/photo$ 1;
        ~^DELETE:/api/v1/organizations/[a-zA-Z0-9_-]+/venues/[a-zA-Z0-9_-]+/photo$ 1;
        ~^POST:/api/v1/users/me/photo/changes$ 1;
        ~^GET:/api/v1/users/me/privacy$ 1;
        ~^POST:/api/v1/users/me/blocks$ 1;
        ~^DELETE:/api/v1/users/me/blocks/[a-zA-Z0-9_-]+$ 1;
        ~^POST:/api/v1/users/me/reports$ 1;
        ~^POST:/api/v1/users/me/deletion$ 1;
        ~^GET:/api/v1/moderation$ 1;
        ~^GET:/api/v1/moderation/[a-zA-Z0-9_-]+/photo$ 1;
        ~^POST:/api/v1/moderation/[a-zA-Z0-9_-]+$ 1;
        ~^POST:/api/v1/users/me/terms$ 1;
        ~^POST:/api/v1/auth/register$ 1;
        ~^POST:/api/v1/auth/login$ 1;
        ~^POST:/api/v1/auth/refresh$ 1;
        ~^POST:/api/v1/auth/verify-email$ 1;
        ~^POST:/api/v1/auth/resend-verification$ 1;
        ~^POST:/api/v1/auth/forgot-password$ 1;
        ~^POST:/api/v1/auth/reset-password$ 1;
        ~^GET:/api/v1/users/me$ 1;
        ~^GET:/api/v1/sessions$ 1;
        ~^POST:/api/v1/auth/logout$ 1;
        ~^DELETE:/api/v1/sessions$ 1;
        ~^DELETE:/api/v1/sessions/[a-zA-Z0-9_-]+$ 1;
        ~^GET:/api/v1/organizations$ 1;
        ~^GET:/api/v1/organizations/[a-zA-Z0-9_-]+/members$ 1;
        ~^GET:/api/v1/organization-invitations$ 1;
        ~^GET:/api/v1/organizations/[a-zA-Z0-9_-]+/players$ 1;
        ~^GET:/api/v1/organizations/[a-zA-Z0-9_-]+/player-claims$ 1;
        ~^GET:/api/v1/organizations/[a-zA-Z0-9_-]+/teams$ 1;
        ~^GET:/api/v1/organizations/[a-zA-Z0-9_-]+/teams/[a-zA-Z0-9_-]+/roster$ 1;
        ~^GET:/api/v1/organizations/[a-zA-Z0-9_-]+/venues$ 1;
        ~^POST:/api/v1/organizations$ 1;
        ~^POST:/api/v1/organizations/[a-zA-Z0-9_-]+/invitations$ 1;
        ~^POST:/api/v1/organization-invitations/[a-zA-Z0-9_-]+/decision$ 1;
        ~^POST:/api/v1/organizations/[a-zA-Z0-9_-]+/transfer-owner$ 1;
        ~^POST:/api/v1/organizations/[a-zA-Z0-9_-]+/players$ 1;
        ~^POST:/api/v1/organizations/[a-zA-Z0-9_-]+/players/[a-zA-Z0-9_-]+/claims$ 1;
        ~^POST:/api/v1/organizations/[a-zA-Z0-9_-]+/player-claims/[a-zA-Z0-9_-]+/review$ 1;
        ~^POST:/api/v1/organizations/[a-zA-Z0-9_-]+/teams$ 1;
        ~^POST:/api/v1/organizations/[a-zA-Z0-9_-]+/teams/[a-zA-Z0-9_-]+/roster$ 1;
        ~^POST:/api/v1/organizations/[a-zA-Z0-9_-]+/venues$ 1;
        ~^PUT:/api/v1/organizations/[a-zA-Z0-9_-]+/members/[a-zA-Z0-9_-]+/role$ 1;
        ~^DELETE:/api/v1/organizations/[a-zA-Z0-9_-]+/teams/[a-zA-Z0-9_-]+/roster/[a-zA-Z0-9_-]+$ 1;
        ~^GET:/api/v1/organizations/[a-zA-Z0-9_-]+/teams/[a-zA-Z0-9_-]+/roles$ 1;
        ~^GET:/api/v1/organizations/[a-zA-Z0-9_-]+/teams/[a-zA-Z0-9_-]+/squads$ 1;
        ~^GET:/api/v1/organizations/[a-zA-Z0-9_-]+/teams/[a-zA-Z0-9_-]+/squads/[a-zA-Z0-9_-]+/players$ 1;
        ~^GET:/api/v1/organizations/[a-zA-Z0-9_-]+/matches$ 1;
        ~^GET:/api/v1/organizations/[a-zA-Z0-9_-]+/matches/[a-zA-Z0-9_-]+$ 1;
        ~^GET:/api/v1/organizations/[a-zA-Z0-9_-]+/matches/[a-zA-Z0-9_-]+/lineups$ 1;
        ~^GET:/api/v1/organizations/[a-zA-Z0-9_-]+/matches/[a-zA-Z0-9_-]+/officials$ 1;
        ~^POST:/api/v1/organizations/[a-zA-Z0-9_-]+/teams/[a-zA-Z0-9_-]+/roles$ 1;
        ~^POST:/api/v1/organizations/[a-zA-Z0-9_-]+/teams/[a-zA-Z0-9_-]+/squads$ 1;
        ~^POST:/api/v1/organizations/[a-zA-Z0-9_-]+/matches$ 1;
        ~^POST:/api/v1/organizations/[a-zA-Z0-9_-]+/matches/[a-zA-Z0-9_-]+/officials$ 1;
        ~^POST:/api/v1/organizations/[a-zA-Z0-9_-]+/matches/[a-zA-Z0-9_-]+/ready$ 1;
        ~^POST:/api/v1/organizations/[a-zA-Z0-9_-]+/matches/[a-zA-Z0-9_-]+/toss$ 1;
        ~^POST:/api/v1/organizations/[a-zA-Z0-9_-]+/matches/[a-zA-Z0-9_-]+/cancel$ 1;
        ~^PUT:/api/v1/organizations/[a-zA-Z0-9_-]+/teams/[a-zA-Z0-9_-]+/squads/[a-zA-Z0-9_-]+/players$ 1;
        ~^PUT:/api/v1/organizations/[a-zA-Z0-9_-]+/matches/[a-zA-Z0-9_-]+/lineups/[a-zA-Z0-9_-]+$ 1;
        ~^DELETE:/api/v1/organizations/[a-zA-Z0-9_-]+/teams/[a-zA-Z0-9_-]+/roles/[a-zA-Z0-9_-]+/[a-zA-Z0-9_-]+$ 1;
        ~^DELETE:/api/v1/organizations/[a-zA-Z0-9_-]+/matches/[a-zA-Z0-9_-]+/officials/[a-zA-Z0-9_-]+/[a-zA-Z0-9_-]+$ 1;
        ~^GET:/api/v1/organizations/[a-zA-Z0-9_-]+/matches/[a-zA-Z0-9_-]+/scorecard$ 1;
        ~^GET:/api/v1/organizations/[a-zA-Z0-9_-]+/matches/[a-zA-Z0-9_-]+/events$ 1;
        ~^GET:/api/v1/organizations/[a-zA-Z0-9_-]+/matches/[a-zA-Z0-9_-]+/report$ 1;
        ~^POST:/api/v1/organizations/[a-zA-Z0-9_-]+/matches/[a-zA-Z0-9_-]+/innings/start$ 1;
        ~^POST:/api/v1/organizations/[a-zA-Z0-9_-]+/matches/[a-zA-Z0-9_-]+/events$ 1;
        ~^POST:/api/v1/organizations/[a-zA-Z0-9_-]+/matches/[a-zA-Z0-9_-]+/events/undo$ 1;
        ~^POST:/api/v1/organizations/[a-zA-Z0-9_-]+/matches/[a-zA-Z0-9_-]+/result/approve$ 1;
        ~^GET:/api/v1/organizations/[a-zA-Z0-9_-]+/matches/[a-zA-Z0-9_-]+/scoring-device$ 1;
        ~^POST:/api/v1/organizations/[a-zA-Z0-9_-]+/matches/[a-zA-Z0-9_-]+/scoring-device$ 1;
        ~^POST:/api/v1/organizations/[a-zA-Z0-9_-]+/matches/[a-zA-Z0-9_-]+/events/batch$ 1;
        ~^PUT:/api/v1/organizations/[a-zA-Z0-9_-]+/matches/[a-zA-Z0-9_-]+/visibility$ 1;
        ~^GET:/api/v1/public/matches$ 1;
        ~^GET:/api/v1/public/matches/[a-zA-Z0-9_-]+/scorecard$ 1;
        ~^GET:/ws/public/live$ 1;
        ~^GET:/ws/public/matches/[a-fA-F0-9-]+$ 1;
        ~^GET:/ws/scores/[a-zA-Z0-9_-]+/[a-zA-Z0-9_-]+$ 1;
        ~^GET:/api/v1/organizations/[a-zA-Z0-9_-]+/tournaments$ 1;
        ~^GET:/api/v1/organizations/[a-zA-Z0-9_-]+/tournaments/[a-zA-Z0-9_-]+$ 1;
        ~^GET:/api/v1/organizations/[a-zA-Z0-9_-]+/tournaments/[a-zA-Z0-9_-]+/entries$ 1;
        ~^GET:/api/v1/organizations/[a-zA-Z0-9_-]+/tournaments/[a-zA-Z0-9_-]+/fixtures$ 1;
        ~^GET:/api/v1/organizations/[a-zA-Z0-9_-]+/tournaments/[a-zA-Z0-9_-]+/fixtures/[a-zA-Z0-9_-]+/attempts$ 1;
        ~^GET:/api/v1/organizations/[a-zA-Z0-9_-]+/tournaments/[a-zA-Z0-9_-]+/standings$ 1;
        ~^POST:/api/v1/organizations/[a-zA-Z0-9_-]+/tournaments$ 1;
        ~^POST:/api/v1/organizations/[a-zA-Z0-9_-]+/tournaments/[a-zA-Z0-9_-]+/entries$ 1;
        ~^POST:/api/v1/organizations/[a-zA-Z0-9_-]+/tournaments/[a-zA-Z0-9_-]+/entries/[a-zA-Z0-9_-]+/review$ 1;
        ~^POST:/api/v1/organizations/[a-zA-Z0-9_-]+/tournaments/[a-zA-Z0-9_-]+/generate$ 1;
        ~^POST:/api/v1/organizations/[a-zA-Z0-9_-]+/tournaments/[a-zA-Z0-9_-]+/fixtures/[a-zA-Z0-9_-]+/schedule$ 1;
        ~^POST:/api/v1/organizations/[a-zA-Z0-9_-]+/tournaments/[a-zA-Z0-9_-]+/advance$ 1;
        ~^POST:/api/v1/organizations/[a-zA-Z0-9_-]+/tournaments/[a-zA-Z0-9_-]+/finish$ 1;
        ~^GET:/api/v1/organizations/[a-zA-Z0-9_-]+/players/[a-zA-Z0-9_-]+/statistics$ 1;
        ~^GET:/api/v1/organizations/[a-zA-Z0-9_-]+/players/[a-zA-Z0-9_-]+/match-history$ 1;
        ~^GET:/api/v1/organizations/[a-zA-Z0-9_-]+/teams/[a-zA-Z0-9_-]+/statistics$ 1;
        ~^GET:/api/v1/organizations/[a-zA-Z0-9_-]+/leaderboards$ 1;
        ~^GET:/api/v1/organizations/[a-zA-Z0-9_-]+/search$ 1;
        ~^GET:/api/v1/organizations/[a-zA-Z0-9_-]+/matches/[a-zA-Z0-9_-]+/awards$ 1;
        ~^GET:/api/v1/organizations/[a-zA-Z0-9_-]+/tournaments/[a-zA-Z0-9_-]+/awards$ 1;
        ~^POST:/api/v1/organizations/[a-zA-Z0-9_-]+/matches/[a-zA-Z0-9_-]+/awards$ 1;
        ~^POST:/api/v1/organizations/[a-zA-Z0-9_-]+/tournaments/[a-zA-Z0-9_-]+/awards$ 1;
        ~^POST:/api/v1/organizations/[a-zA-Z0-9_-]+/awards/[a-zA-Z0-9_-]+/revoke$ 1;
        ~^PUT:/api/v1/organizations/[a-zA-Z0-9_-]+/tournaments/[a-zA-Z0-9_-]+/visibility$ 1;
        ~^GET:/api/v1/public/tournaments$ 1;
        ~^GET:/api/v1/public/tournaments/[a-zA-Z0-9_-]+$ 1;
        ~^GET:/api/v1/users/me/profile$ 1;
        ~^GET:/api/v1/users/me/photo$ 1;
        ~^GET:/api/v1/organizations/[a-zA-Z0-9_-]+/photos/[a-zA-Z0-9_-]+/[a-zA-Z0-9_-]+$ 1;
        ~^PUT:/api/v1/users/me/profile$ 1;
        ~^PUT:/api/v1/users/me/photo$ 1;
        ~^PUT:/api/v1/organizations/[a-zA-Z0-9_-]+/photos/[a-zA-Z0-9_-]+/[a-zA-Z0-9_-]+$ 1;
        ~^DELETE:/api/v1/users/me/photo$ 1;
        ~^DELETE:/api/v1/organizations/[a-zA-Z0-9_-]+/photos/[a-zA-Z0-9_-]+/[a-zA-Z0-9_-]+$ 1;
        ~^POST:/api/v1/users/me/password$ 1;
        ~^GET:/api/v1/users/me/notification-preferences$ 1;
        ~^GET:/api/v1/users/me/notifications$ 1;
        ~^GET:/api/v1/users/me/followed-matches$ 1;
        ~^GET:/api/v1/users/me/security-activity$ 1;
        ~^GET:/api/v1/organizations/[a-zA-Z0-9_-]+/audit$ 1;
        ~^PUT:/api/v1/users/me/notification-preferences$ 1;
        ~^PUT:/api/v1/users/me/followed-matches/[a-zA-Z0-9_-]+$ 1;
        ~^DELETE:/api/v1/users/me/followed-matches/[a-zA-Z0-9_-]+$ 1;
        ~^POST:/api/v1/users/me/notifications/[a-zA-Z0-9_-]+/read$ 1;
        ~^POST:/api/v1/users/me/notifications/read-all$ 1;
    }
    map "$uri:$http_upgrade" $upgrade {
        default "";
        ~*^/ws/public/live:websocket$ websocket;
        ~*^/ws/public/matches/[a-f0-9-]+:websocket$ websocket;
        ~*^/ws/scores/[^/]+/[^/]+:websocket$ websocket;
    }
    map $upgrade $gc_connection_header {
        default close;
        websocket upgrade;
    }
    # Funnel is a local proxy. Use aggregate limits without trusting client IP headers.
    limit_req_zone $server_name zone=api:1m rate=60r/s;
    limit_conn_zone $server_name zone=clients:1m;
    server {
        listen 127.0.0.1:18084;
        server_name localhost;
        client_max_body_size 6m;
        client_body_timeout 20s;
        client_header_timeout 10s;
        limit_req zone=api burst=100 nodelay;
        limit_req_status 429;
        limit_conn clients 150;
        limit_conn_status 429;
        location / {
            if ($allowed = 0) { return 404; }
            if ($request_uri ~ "^[^?]*[%.;]") { return 404; }
            if ($request_uri ~ "^[^?]*//") { return 404; }
            proxy_http_version 1.1;
            proxy_set_header Host localhost;
            proxy_set_header Forwarded "";
            proxy_set_header X-Forwarded-For "";
            proxy_set_header X-Forwarded-Host "";
            proxy_set_header X-Forwarded-Port "";
            proxy_set_header X-Forwarded-Proto https;
            proxy_set_header X-Real-IP "";
            proxy_set_header Upgrade $upgrade;
            proxy_set_header Connection $gc_connection_header;
            proxy_connect_timeout 5s;
            proxy_read_timeout 1h;
            proxy_pass http://127.0.0.1:8080;
        }
    }
}
NGINX
if [[ "$mode" == --print-config ]]; then
    cat "$tmp"
    exit 0
fi

# A 401 confirms that the request reached Spring Security without a session.
# Never send credentials, real IDs or data during the smoke test.
probe() {
    local code
    code=$(curl --noproxy '*' -sS --max-time 8 -o /dev/null -w '%{http_code}' \
        -X "$1" "$target$2") || return 1
    echo "$1 $2 HTTP $code (expected $3)"
    [[ "$code" == "$3" ]]
}
verify_gateway() {
    local uuid=00000000-0000-0000-0000-000000000000
    local method base="/api/v1/organizations/$uuid" resource
    probe GET '/api/v1/public/matches?limit=1' 200 || return 1
    probe GET /actuator/health 404 || return 1
    probe GET /api/v1/admin 404 || return 1
    probe GET "$base/directory-edits" 404 || return 1
    probe POST "$base/directory-edits" 401 || return 1
    probe POST "$base/changes" 401 || return 1
    for resource in players teams venues; do
        probe PUT "$base/$resource/$uuid" 401 || return 1
        probe POST "$base/$resource/$uuid/edit" 401 || return 1
    done
    probe PUT "$base/teams/$uuid/roster/$uuid" 401 || return 1
    probe PUT "$base/teams/$uuid/squads/$uuid" 401 || return 1
    probe DELETE "$base/player-claims/$uuid" 401 || return 1
    for method in GET PUT DELETE; do
        probe "$method" "$base/venues/$uuid/photo" 401 || return 1
    done
    probe GET "/api/v1/users/me/privacy" 401 || return 1
    probe POST "/api/v1/users/me/blocks" 401 || return 1
    probe DELETE "/api/v1/users/me/blocks/$uuid" 401 || return 1
    probe POST "/api/v1/users/me/reports" 401 || return 1
    probe POST "/api/v1/users/me/deletion" 401 || return 1
    probe GET "/api/v1/moderation" 401 || return 1
    probe GET "/api/v1/moderation/$uuid/photo" 401 || return 1
    probe POST "/api/v1/moderation/$uuid" 401 || return 1
    probe POST /api/v1/users/me/terms 401 || return 1
    probe POST /api/v1/users/me/photo/changes 401 || return 1
}
if [[ "$mode" == --check ]]; then
    verify_gateway
    exit 0
fi

if [[ "$mode" == --update ]]; then
    if (( EUID != 0 )); then
        echo 'Run sudo bash <script> --update from a reviewed local file.' >&2
        exit 1
    fi
    exec 9>/run/lock/gc-auto-deploy.lock
    flock -n 9 || { echo 'Deployment busy. Retry shortly.'; exit 1; }
    # Verify the original single-file mount before writing anything.
    test -f "$conf" && test ! -L "$conf" || exit 1
    mount=$(docker inspect -f '{{range .Mounts}}{{if eq .Destination "/etc/nginx/nginx.conf"}}{{.Source}}:{{.RW}}{{end}}{{end}}' "$name")
    [[ "$mount" == "$conf:false" ]] || { echo 'Unexpected config mount'; exit 1; }
    docker exec "$name" cat /etc/nginx/nginx.conf | cmp - "$conf"
    if cmp -s "$conf" "$tmp"; then
        echo 'Configuration already installed. Checking active routes.'
        verify_gateway
        exit 0
    fi
    local_hash=$(sha256sum "$conf" | cut -d' ' -f1)
    [[ "$local_hash" == 29387e653522bfed7018f619f601d9f2aa494119e52d95226067a860131be0ab ||
       "$local_hash" == 47aa73e8bff2ef556075cda89f681c344b0f4951f8697ac6e6dd237972420ec8 ||
       "$local_hash" == 7c43dd53d4077f5c0afb3ec08ee116321758465dcc821dd472a642eb32b87762 ]] || {
        echo 'Local gateway configuration differs. No files changed.'
        exit 1
    }
    image=$(docker inspect -f '{{.Image}}' "$name")
    chmod 0644 "$tmp"
    docker run --rm --network none --read-only --user 101:101 --cap-drop ALL \
        --security-opt no-new-privileges --tmpfs /tmp:rw,nosuid,nodev,noexec,size=96m,mode=1777 \
        --mount "type=bind,source=$tmp,target=/etc/nginx/nginx.conf,readonly" \
        --entrypoint nginx "$image" -t
    backup=$(mktemp "$conf.before-XXXXXXXX")
    cp -p "$conf" "$backup"
    echo "Backup: $backup"
    restore() {
        echo "Gateway check failed, restoring $backup" >&2
        cat "$backup" > "$conf" && docker exec "$name" nginx -t && docker kill -s HUP "$name" || echo "Manual restore required: $backup" >&2
    }
    trap 'restore; rm -f "$tmp"' EXIT
    trap 'exit 1' HUP INT TERM
    # Preserve the inode used by the read-only bind mount.
    cat "$tmp" > "$conf"
    docker exec "$name" nginx -t
    docker kill -s HUP "$name"
    sleep 2
    verify_gateway
    trap - HUP INT TERM
    trap 'rm -f "$tmp"' EXIT
    echo 'Gateway updated and checked.'
    exit 0
fi

sudo -v
sudo docker info >/dev/null
if sudo docker container inspect "$name" >/dev/null 2>&1; then
  echo "Gateway already exists. Leaving it unchanged."
  exit 1
fi
if [[ -n $(ss -lntH 'sport = :18084') ]]; then
  echo "Port 18084 is occupied. Nothing changed."
  exit 1
fi
curl --noproxy '*' -fsS --max-time 8 'http://127.0.0.1:8080/api/v1/public/matches?limit=1' >/dev/null
sudo docker pull "$image"
id=$(sudo docker image inspect --format '{{.Id}}' "$image")
sudo install -m 0644 "$tmp" "$conf"
opts=(--network host --read-only --user 101:101 --cap-drop ALL
      --security-opt no-new-privileges --tmpfs /tmp:rw,nosuid,nodev,noexec,size=96m,mode=1777
      --mount "type=bind,source=$conf,target=/etc/nginx/nginx.conf,readonly"
      --entrypoint nginx)
sudo docker run --rm "${opts[@]}" "$id" -t
sudo docker run -d --name "$name" --restart unless-stopped "${opts[@]}" "$id" -g 'daemon off;'
check() {
    local code
    code=$(curl --noproxy '*' -sS --max-time 10 -o /dev/null -w '%{http_code}' "$target$1") || return 1
    echo "$1 HTTP $code"
    [[ "$code" == "$2" ]]
}
sleep 2
if verify_gateway && check '/api/v1/public/matches?limit=1' 200 &&
   check '/actuator/health' 404 &&
   check '/api/v1/users/me' 401 &&
   check '/api/v1/admin' 404; then
    echo 'Local gateway passed. Check sudo tailscale serve status before publishing on an unused port.'
else
    echo 'Gateway checks failed. Removing the new gateway.'
    sudo docker logs --tail 10 "$name"
    sudo docker rm -f "$name"
    exit 1
fi
