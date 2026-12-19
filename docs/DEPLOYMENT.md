# Ubuntu production deployment
Prerequisites: supported Ubuntu host, Docker Engine and Compose v2, outbound SMTP service, public DNS hostname pointing to this host and inbound TCP 80/443 reachable for HTTPS. For a LAN-only server or CGNAT, configure a trusted private TLS solution or tunnel separately; do not disable Android certificate validation. No production server has been provisioned by this repository change.

Clone gc-be to /opt/gullycricket/gc-be and copy .env.example to .env (chmod 600). Set a strong randomly generated DB_PASSWORD, GC_DOMAIN, MAIL_FROM and real SMTP settings. Do not commit .env. SMTP uses STARTTLS by default; adapt to your provider. SMTP credentials must be available for native account verification. Retain secrets in a protected separate recovery location. Do not publish PostgreSQL or host port 8080. The base compose binds API only to loopback; Caddy exposes HTTPS to API and WebSocket routes. Caddy persists certificates in named volumes.

Start: docker compose -f compose.yaml -f compose.prod.yaml up -d --build
Check: docker compose -f compose.yaml -f compose.prod.yaml ps
Local health: curl --fail http://127.0.0.1:8080/actuator/health
External smoke: curl --fail https://YOUR_HOST/api/v1/public/matches
Build Android with -PGC_API_URL=https://YOUR_HOST (real trusted HTTPS hostname).

Configure the included systemd timers as described in BACKUP_RESTORE.md. Confirm both manual jobs succeed before considering production ready. Monitor free space and failed jobs. Docker starts on boot and services restart automatically. Restrict SSH, enable firewall rules with awareness that published Docker ports can bypass UFW, update base images and OS deliberately, and test backups before upgrades. Do not use docker compose down -v on production. Deployment requires actual DNS, certificates, SMTP, device tests and load/security review. The native forwarded-header strategy assumes only the trusted Caddy proxy can access the API from outside the host; do not expose backend directly. Verify client IP handling and rate limits in the deployed environment.

## CI-verified container images

The Backend CI workflow runs tests, builds the Docker image, and exercises a disposable PostgreSQL backup and restore. On a successful push to main, the publish job uploads the exact image tested by that workflow to GitHub Container Registry. Images are tagged `sha-<full-commit-sha>` and `main`. Use a commit-specific tag to locate the tested image, then pin its registry digest in the deployment configuration; do not deploy the moving main tag blindly.

The registry repository is `ghcr.io/yeragorlachandrababu/gc-be`. For a private package, use a least-privilege read-only package credential on the deployment host. Never place that credential, database credentials, or local deployment state in Git. The CI publish job uses its own scoped workflow token and does not connect to the deployment host.

To switch an existing host from local builds to registry images, retain a local tag for the current application image, verify an off-host database backup, and apply a separate Compose override that sets the API image to the selected registry digest. Recreate only the API with `--no-deps --no-build --pull never` after pulling that digest. Keep the existing database container, named volume, network, environment, and private port bindings. Verify the local actuator health endpoint and a representative authenticated application operation before considering the deployment complete.

An unattended deployer should confirm successful CI for the exact target commit, refuse unexpected history rewrites, hold migration, configuration, and infrastructure changes for manual review, and stop on failed backup or restore verification. If the new API does not become healthy, retain diagnostics, restore the previous application image where schema compatibility has been established, and suspend further automated deployments until reviewed. Reverting an image does not undo database migrations or application-level writes. Never automatically overwrite the active database with a backup.

Host-specific timers, monitoring URLs, registry credentials, and deployment state are managed separately from the repository. Include non-secret deployment scripts and state in protected configuration backups; keep registry and monitoring credentials in a separate secure recovery location.
