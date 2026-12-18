# Backup and recovery
Daily logical PostgreSQL backups use a custom-format consistent pg_dump. All committed tables, events, account data and stored photos are included. Local Android deliveries not yet uploaded are not in server backups. Files are private (umask 077), checksummed, archive-index checked, and only published after successful dump. Default directory /var/backups/gullycricket; retention 14 days minimum configurable to 2. Pruning happens only after successful new dump. Backups are not separately encrypted and remain sensitive. Use an encrypted backup volume and an encrypted off-host copy (e.g. separate NAS/backup service). Same-disk backup is not protection from disk loss. Credentials, TLS configuration and external services are separate from database backup.

Automatic scheduling on Ubuntu (repository at /opt/gullycricket/gc-be; adjust unit paths if different):
    sudo install -m 0644 deploy/systemd/gc-backup.{service,timer} deploy/systemd/gc-restore-check.{service,timer} /etc/systemd/system/
    sudo systemctl daemon-reload
    sudo systemctl start gc-backup.service
    sudo systemctl start gc-restore-check.service
    sudo systemctl enable --now gc-backup.timer gc-restore-check.timer
    systemctl list-timers 'gc-*'
    sudo journalctl -u gc-backup.service -u gc-restore-check.service

Daily backup at 02:30 local host time, weekly isolated restoration Sunday 04:30, both persistent with randomized delay. The restore check validates checksum, creates a disposable PostgreSQL 17 container with no network or production volumes, restores with --exit-on-error and queries key tables. Failed checks exit nonzero and log to journald. Verify monitoring/alert delivery separately. Test manually with bash scripts/verify-backup.sh /absolute/path/gc-TIMESTAMP.dump.

Disaster recovery: stop all writers, preserve the damaged database and existing backups, choose a verified archive, restore into a NEW isolated database using matching PostgreSQL version and protected credentials, run application migration/health and representative account/match/score checks, then deliberately cut over the API connection. Never blindly restore into the active database or delete its volume. Revoke restored sessions if incident requires it. Document archive timestamp and expected recovery point; daily schedule implies up to about 24h of server writes at risk on catastrophic loss (longer if jobs fail). Off-host replication, point-in-time recovery, encryption key management and actual server restore drills remain operational tasks. No production restoration has been run.
