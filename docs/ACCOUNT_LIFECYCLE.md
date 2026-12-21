# Gully Cricket private operator runbook

Use the database owner on a private administrative connection. These are manual operations. There is no public erasure or report-resolution endpoint. Never place credentials, reporter identities or personal data in tickets or logs.

## Reports

Review the private queue, verify the target and inspect the exact image in the club before acting. Keep the reporter confidential. Escalate severe incidents and record actions in restricted operator records.

```sql
SELECT r.id,r.created_at,r.kind,r.organization_id,r.target,r.reason,p.updated_at
FROM safety_reports r LEFT JOIN resource_photos p ON p.organization_id=r.organization_id AND
 ((r.kind='PLAYER' AND p.player_id=r.target) OR (r.kind='TEAM' AND p.team_id=r.target) OR (r.kind='VENUE' AND p.venue_id=r.target))
WHERE r.reviewed_at IS NULL ORDER BY r.created_at;
```

Call `resolve_safety_report(ticket,decision,expected_photo)` with the reviewed UUID and exact timestamp for REMOVED_PHOTO. Replacements after submission are protected. For DISMISSED or ACTION_TAKEN omit the timestamp. Use ACTION_TAKEN only after a separate intervention. Review other reports independently. Confirm removal on refreshed devices.

## Erasure

1. Review `SELECT user_id,requested_at FROM deletion_requests ORDER BY requested_at`. Verify the request with the account holder, synchronize every device and arrange ownership and live scoring handoffs. For sole owners resolve club succession with the requester before proceeding.
2. Review independent records manually, including unclaimed profiles, shared team and venue images, text, exports, mail and logs. Resolve personal details in them separately. Never assume account erasure removes those copies.
3. Stop API writers and mail workers. Use a private database transaction. Call `erase_requested_account(subject,expected_request)` with the verified UUID and exact request timestamp. Check DELETED status, missing credentials, absent personal photos and intact scorecards before commit. Roll back on any discrepancy. Restart services and verify access denial. Do not resubmit a completed request.
4. Retain a restricted removal ledger outside the restore set. After restores reapply verified removals before reconnecting users. Define backup expiry, operator contact, legal holds and response deadlines before launch. Ask users to clear local copies on each device after sync.

Historical actor references, score events, revoked session IDs required by events, audit events and report references are pseudonymous and remain linkable. Shared club content is independent. This is not full anonymization of every free-text field or external copy.

## In-app club reviewers

Access starts empty. Verify the designated owner or admin and club separately. In a private psql session set club_id and reviewer_id to those verified UUIDs. Run only the intended statement.

Grant access to one club

```sql
INSERT INTO club_moderators(organization_id,user_id)
SELECT organization_id,user_id FROM organization_memberships
WHERE organization_id=:'club_id' AND user_id=:'reviewer_id' AND role IN ('OWNER','ADMIN')
ON CONFLICT DO NOTHING;
```

Revoke access

```sql
DELETE FROM club_moderators WHERE organization_id=:'club_id' AND user_id=:'reviewer_id';
```

Membership removal or demotion to member clears a grant. Transfer to admin retains an existing grant. Review grants during handoffs. The app excludes member reports targeting the reviewer. Operators must still monitor the private queue for conflicts, unassigned clubs and escalations. Review only the necessary photo. Older reports without a captured revision require manual review. Mark action taken only after completing the intervention.
