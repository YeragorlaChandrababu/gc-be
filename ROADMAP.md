# Implementation roadmap
- [ ] 1 Foundation: build, PostgreSQL, Flyway, health, CI, deployment.
- [ ] 2 Identity: verified registration, username/email login, Argon2id, rotating sessions, recovery, MFA, device revocation and scoped permissions.
- [ ] 3 Organizations, players independent of accounts, reviewed claims, teams, effective-dated memberships, squads and venues.
- [ ] 4 Match lifecycle, versioned cricket rules, immutable scoring events, scorecards and audited corrections.
- [ ] 5 Idempotent offline sync, optimistic revisions, authorized scoring sessions, transactional outbox and live WebSockets.
- [ ] 6 Tournaments, eligibility, fixture generation, standings and playoff progression.
- [ ] 7 Statistics, public APIs and privacy controls.
- [ ] 8 Media, notifications, moderation, administrative APIs and audit.
- [ ] 9 Android contracts, integration and end-to-end tests.
- [ ] 10 Production hardening, HTTPS, automated backups, tested restoration and deployment.
Phase 1 initial scaffold and identity schema are committed; runtime verification, CI and full deployment acceptance remain open.

Batch 2: native registration, email verification, login, opaque rotating tokens, password recovery and session APIs committed. CI, SMTP delivery, MFA, authorization and production abuse controls remain to verify or implement.

Batch 3: organization membership, invitations, ownership transfer, independent players, reviewed claims, teams, roster history and venues implemented; verification, delegated roles, shared identities, squads and scheduling remain open.

Batch 4: team delegation, season-labeled squads, match scheduling, venue/team overlap checks, lineup snapshots, officials, readiness, toss and cancellation. Scoring, tournament-specific squads, cross-org sharing and full lifecycle remain pending.

Batch 5: version-1 limited-overs scoring, immutable event storage, innings state, optimistic revisions, exact retry acknowledgement, undo, result approval and scorecard endpoints. Full rules coverage, live sync, device leases, bulk offline upload, and finalized corrections remain open.

Batch 6 initial: explicit scorer session lease, audited handover, atomic delivery batches, persistent scoring outbox and private-by-default match visibility. Public read and live broadcast transport, client queue and conflict review remain open.

Batch 6: public aggregate scorecards, authenticated live score WebSocket and single-instance durable outbox dispatch implemented. Android queue, reconnect client, public streaming and end-to-end live transport testing remain pending.

Batch 7: tournament configuration, entries, squad snapshots, round-robin/group league and seeded knockout fixtures, match scheduling, standings and NRR, replay history, manual advancement/finalization. Group-to-playoff qualification, no-result adjudication, DLS, awards and public tournament APIs remain pending.

Batch 8: rebuildable finalized-match statistics, player/team records, format and tournament filters, leaderboards and organization search. Awards and public tournament visibility schema added; endpoints and verification follow.

Batch 8 adds reviewed player awards with revocation history, public tournament listings and sanitized fixture pages. Group playoffs, advanced scorecards, public player privacy controls, performance benchmarks and full end-to-end UI remain open.

Batch 8 follow-up: two-group league-to-knockout competition, cross-group semifinals, approved winner progression and tie-safe qualification implemented. Arbitrary group counts/playoff seeds and formal tie-break adjudication remain pending.

Batch 9: profile edits, theme preferences, password changes and private normalized account/player/team/venue photos. Public media consent and object storage remain open.

Batch 9 adds transactional in-app notifications, user preferences, followed matches, own security activity and organization audit reports. Push notifications, account deletion/suspension workflow, global moderation and retention policies remain pending.

Batch 15 production foundation: Caddy HTTPS compose overlay, SMTP configuration, atomic checksummed PostgreSQL backup scripts, daily systemd timer, weekly isolated restoration verification and deployment/recovery runbooks. Actual host installation, off-host encrypted backup, alerting, load/security checks remain pending.

Batch 16: public scorecard adds aggregate wide/no-ball/bye/leg-bye totals to existing innings projections; no player identifiers, names, or private scoring events are exposed. Integration coverage checks extras against an approved match.

Batch 17: authenticated, revision-consistent report endpoint with effective-delivery commentary, per-over runs and wickets, fall of wickets and partnerships; excludes undone deliveries and uses persisted scoring states. Recent commentary bounded to 100 per innings; pathological journals above 10,000 effective events require a future paginated reporting path. No schema or deployment changes.

Batch 18: repeatable-read tournament detail progress based on the current attempt per generated fixture, complete private/public knockout bracket projections independent of fixture paging, and integration tests for replay counting and sanitized public projections. No database migration.

## Batch 20 · Scoring reliability

- [x] Check the five-bowler minimum for T20 and ODI during scheduling and readiness, ahead of innings start. Small teams retain custom and short-pitch formats.
- [x] Existing scoring protocol supports idempotent innings starts and ordered delivery batches. Preserve event IDs across retries.
- [ ] Exercise disconnected chase, lost acknowledgement and device handover against the deployed service with two devices.
- [ ] Finalized corrections and interrupted-match adjudication remain separate work.

## Batch 21 · Local rules and dismissals
- [x] Run-outs with completed runs, crossing and optional club fielder attribution.
- [x] Retired hurt with return at a wicket or retirement, retired out and between-ball reporting.
- [x] Short pitch options for one-tip catches, consecutive overs and a lone final batter. Existing fixtures keep their defaults.
- [ ] Season fielding leaderboards, automatic retirement thresholds and configurable bowler caps.

## Batch 22 · Privacy and safety

- [x] Password-confirmed requests from Android and GET /api/v1/delete-account. Repeated submissions retain the first request.
- [x] Private reports on club records and members. Blocking declines pending invitations from that sender and prevents new ones across clubs.
- [ ] Before public release assign an operator, publish contact, retention and response times, validate operator erasure and validate backup expiry. Requests alone do not erase anything.

## Batch 23 · Operator controls

- [x] Guarded account erasure with club and scoring handoff checks. Private moderation decisions with photo replacement protection.
- [x] Test privacy notice at /api/v1/privacy and versioned community acceptance records.
- [ ] Confirm retention, support contact, operator staffing, backup reconciliation and enforcement on legacy clients before public release.

See [operator procedures](docs/ACCOUNT_LIFECYCLE.md).

## Batch 24 · Club moderation

- [x] Explicit per-club grants, private queue, version-checked photo review, decisions and reviewer audit.
- [ ] Assign reviewers, verify handoffs and exercise operator escalation in a pilot club.

## Batch 25 · Innings limits

- [x] Optional bowler caps and retirement thresholds for T5, T10, Custom and Short pitch matches and tournament fixtures.
- [x] Retirement on threshold crossing with a new batter in the same event. Winning, final and wicket balls take priority. No forced retirement without an unused batter. Returning batters retain figures.
- [ ] Pilot offline replay across two devices. Upgrade scorers before enabling retirement on new fixtures.

## Batch 26 · Club synchronization and public scorecards

- [x] Ordered client change receipts with access checks and original-value comparisons for directory edits.
- [x] Registration records community acceptance. Profile returns accepted version and change endpoint availability.
- [x] Public full scorecards offer anonymized breakdowns, C/VC roles, over tokens, partnerships and wickets.
- [ ] Keep scoring authorization, approvals, roster removals and security changes online. Test deployment against existing installations.

## Batch 27 · Offline lineup and claim commands

- [x] Recheck eligibility and roles on replay. Compare the selected team's players, substitutes and captaincy before replacing its lineup.
- [x] Deduplicate claim submissions, withdrawals and tournament registrations through existing receipts. Keep approvals online.
- [ ] Field-test simultaneous organizer changes on two devices.
