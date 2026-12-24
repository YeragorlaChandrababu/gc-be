"""Offline gateway policy regression check. No Docker or server required."""
import re
import subprocess
from pathlib import Path

script = Path(__file__).resolve().with_name("funnel-gateway.sh")
config = subprocess.check_output(["bash", str(script), "--print-config"], text=True)
policy = config.split('map "$request_method:$uri" $allowed {')[1].split('}', 1)[0]
assert "default 0;" in policy
patterns = re.findall(r"~(\^\S+\$) 1;", policy)
assert patterns and len(patterns) == len(set(patterns))

def allowed(method, path):
    return any(re.fullmatch(rule, method + ":" + path) for rule in patterns)

base = "/api/v1/organizations/10000000-0000-0000-0000-000000000001"
for group in ("players", "teams", "venues"):
    item = f"{base}/{group}/test-id"
    assert allowed("PUT", item)
    assert allowed("POST", item + "/edit")
    assert not allowed("POST", item + "/edit/more")
    assert not allowed("DELETE", item)
for operation in ("changes", "directory-edits"):
    for verb in ("POST", "PUT", "GET", "DELETE", "PATCH"):
        assert allowed(verb, base + "/" + operation) == (verb == "POST")
for resource in ("roster", "squads"):
    assert allowed("PUT", base + "/teams/t/" + resource + "/entry")
assert allowed("DELETE", base + "/player-claims/claim")
for verb in ("GET", "PUT", "DELETE"):
    assert allowed(verb, base + "/venues/v/photo")
for operation in ("terms", "photo/changes"):
    assert allowed("POST", "/api/v1/users/me/" + operation)
for path in ("/actuator/health", "/api/v1/admin", base + "/unrecognized"):
    assert not allowed("GET", path)
assert allowed("GET", "/api/v1/public/matches")
assert allowed("GET", "/ws/scores/org/match")
assert allowed("GET", "/api/v1/users/me/privacy")
assert allowed("POST", "/api/v1/users/me/blocks")
assert allowed("DELETE", "/api/v1/users/me/blocks/id")
assert allowed("POST", "/api/v1/users/me/reports")
assert allowed("POST", "/api/v1/users/me/deletion")
assert allowed("GET", "/api/v1/moderation")
assert allowed("GET", "/api/v1/moderation/id/photo")
assert allowed("POST", "/api/v1/moderation/id")
assert not allowed("GET", "/api/v1/users/me/deletion")
assert not allowed("POST", "/api/v1/users/me/privacy")
assert not allowed("GET", "/api/v1/moderation/id")
assert allowed("GET", "/ws/public/live")
assert allowed("GET", "/ws/public/matches/abc-123")
assert not allowed("POST", "/ws/public/live")
assert not allowed("GET", "/ws/public/matches/abc-123/private")
assert not allowed("GET", "/ws/public/other")
assert "~*^/ws/public/live:websocket$ websocket;" in config
print("Gateway policy checks passed")
