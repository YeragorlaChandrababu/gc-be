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
if check '/api/v1/public/matches?limit=1' 200 &&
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
