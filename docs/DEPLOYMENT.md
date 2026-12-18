# Ubuntu production deployment
Prerequisites: supported Ubuntu host, Docker Engine and Compose v2, outbound SMTP service, public DNS hostname pointing to this host and inbound TCP 80/443 reachable for HTTPS. For a LAN-only server or CGNAT, configure a trusted private TLS solution or tunnel separately; do not disable Android certificate validation. No production server has been provisioned by this repository change.

Clone gc-be to /opt/gullycricket/gc-be and copy .env.example to .env (chmod 600). Set a strong randomly generated DB_PASSWORD, GC_DOMAIN, MAIL_FROM and real SMTP settings. Do not commit .env. SMTP uses STARTTLS by default; adapt to your provider. SMTP credentials must be available for native account verification. Retain secrets in a protected separate recovery location. Do not publish PostgreSQL or host port 8080. The base compose binds API only to loopback; Caddy exposes HTTPS to API and WebSocket routes. Caddy persists certificates in named volumes.

Start: docker compose -f compose.yaml -f compose.prod.yaml up -d --build
Check: docker compose -f compose.yaml -f compose.prod.yaml ps
Local health: curl --fail http://127.0.0.1:8080/actuator/health
External smoke: curl --fail https://YOUR_HOST/api/v1/public/matches
Build Android with -PGC_API_URL=https://YOUR_HOST (real trusted HTTPS hostname).

Configure the included systemd timers as described in BACKUP_RESTORE.md. Confirm both manual jobs succeed before considering production ready. Monitor free space and failed jobs. Docker starts on boot and services restart automatically. Restrict SSH, enable firewall rules with awareness that published Docker ports can bypass UFW, update base images and OS deliberately, and test backups before upgrades. Do not use docker compose down -v on production. Deployment requires actual DNS, certificates, SMTP, device tests and load/security review. The native forwarded-header strategy assumes only the trusted Caddy proxy can access the API from outside the host; do not expose backend directly. Verify client IP handling and rate limits in the deployed environment.
