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


## Existing home-server: verified automatic deployment

The installation at `/opt/apps/gc-be` uses local root-owned copies of `deploy/gc-auto-deploy` and `deploy/gc-deploy-approve`. Keep the existing systemd service/timer, database and mail overrides. These helpers are intentionally not self-updating: review and install a pinned repository revision before switching the host's executable. The state directory `/etc/gc-deploy` must be root-owned mode 700. Verify that the checkout is clean on main and matches `deployed-revision`; the local Compose project is gc-be and the release tag for the currently running image must still exist locally.

### Install/update the helpers

Run as the normal server operator (cy), using the full reviewed commit SHA as RELEASE. This downloads only the two scripts and their local test from the reviewed Git tree; it does not update the server checkout, replace the database, or change the timer.

```bash
cd /opt/apps/gc-be
git fetch origin main
RELEASE=REPLACE_WITH_FULL_REVIEWED_COMMIT_SHA
stage=$(mktemp -d)
(
  set -e
  trap 'rm -rf -- "$stage"' EXIT
  for name in gc-auto-deploy gc-deploy-approve test-auto-deploy.sh; do
    git show "$RELEASE:deploy/$name" > "$stage/$name"
    bash -n "$stage/$name"
  done
  bash "$stage/test-auto-deploy.sh"
  sudo flock /run/lock/gc-auto-deploy.lock bash -c '
    set -e
    chown root:root /etc/gc-deploy
    chmod 700 /etc/gc-deploy
    cp -a /usr/local/sbin/gc-auto-deploy "/usr/local/sbin/gc-auto-deploy.before-$(date -u +%Y%m%dT%H%M%SZ)"
    install -o root -g root -m 0755 "$1/gc-auto-deploy" /usr/local/sbin/gc-auto-deploy
    install -o root -g root -m 0755 "$1/gc-deploy-approve" /usr/local/sbin/gc-deploy-approve
  ' bash "$stage"
)
sudo /usr/local/sbin/gc-auto-deploy --review
```

The review command lists the candidate, deployed revision, expected schema and sensitive paths. Review the full diff locally using `git diff <deployed-sha> <candidate-sha>`, especially CI workflows, Dockerfile, Compose, scripts and migration SQL. For a reviewed candidate, run:

```bash
sudo /usr/local/sbin/gc-deploy-approve <full-reviewed-candidate-sha>
```

This approval is usable only for the exact current origin/main SHA in that invocation. If CI is incomplete, the remote advances or backup/restore verification fails, review/retry the exact candidate. Kotlin code/test and Markdown-only updates can deploy automatically; other paths require review. Previously applied migration files cannot be changed or deleted, and older versions cannot be inserted even with approval. The helper accepts the integer-versioned Flyway SQL filenames used by this project. Compose/infrastructure changes are sensitive: the deployer recreates only the API, and any necessary database, volume, network or service changes require a separate operator plan.

Before switching a release, the script checks the running image, health and full successful migration history, resolves the target registry digest, runs the existing encrypted backup and isolated restoration jobs, and preserves the previous image and override. It then writes a persistent block marker, fast-forwards the checkout to the exact candidate, recreates only the API and verifies the actual running image, health and complete expected Flyway migration history. Only then does it update the deployed SHA and clear the marker. No local Git reset, moving image tag, automatic database restoration, or automatic migration downgrade is used.

### Monitoring and interruption recovery

```bash
sudo systemctl status gc-auto-deploy.timer --no-pager
sudo journalctl -u gc-auto-deploy.service -n 40 --no-pager
sudo cat /etc/gc-deploy/deployed-revision
sudo cat /etc/gc-deploy/last-status
sudo tail -n 20 /etc/gc-deploy/history.log
```

The journal records deferrals and failed checks; manually approved commands also write significant transitions to the root-only status/history files. Repeated identical deferrals do not append another history entry. A failed or interrupted switch leaves `deployment-blocked`, `previous-revision`, `previous-compose.yaml`, `rollback-image` and `candidate-image` for review. Do not remove the block to retry blindly. If the candidate is in fact running and healthy, and its checkout, pinned image and complete schema are correct, the operator can complete the interrupted transaction with `sudo /usr/local/sbin/gc-auto-deploy --finalize <blocked-full-sha>`. This does not recreate containers or rerun migrations.

If the candidate is unhealthy, inspect the API logs and Flyway history first. The old image and previous override are retained, but rollback is deliberately not automatic: a healthy older image does not establish compatibility with new database migrations or writes. Plan the recovery with the verified backup, confirmed schema compatibility and preserved data, and reconcile the checkout, override and running image before updating deployment state. Never delete the PostgreSQL volume or automatically restore over the active database. After the new deployer is installed, future revisions of its own scripts also require explicit review and a separate root-owned installation.
