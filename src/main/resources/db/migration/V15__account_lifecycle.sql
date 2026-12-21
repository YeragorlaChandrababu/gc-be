CREATE TABLE community_acceptances (
 user_id uuid PRIMARY KEY REFERENCES users(id), revision integer NOT NULL CHECK(revision>0),
 accepted_at timestamptz NOT NULL DEFAULT now()
);
ALTER TABLE safety_reports ADD COLUMN resolution text CHECK(resolution IN ('DISMISSED','REMOVED_PHOTO','ACTION_TAKEN'));
CREATE INDEX safety_review_queue ON safety_reports(created_at) WHERE reviewed_at IS NULL;

-- Private maintenance operations. Neither function grants privileges to its caller.
CREATE FUNCTION resolve_safety_report(ticket uuid, decision text, expected_photo timestamptz DEFAULT NULL)
RETURNS void LANGUAGE plpgsql SECURITY INVOKER SET search_path=pg_catalog,public AS $$
DECLARE r safety_reports%ROWTYPE;
BEGIN
 SELECT * INTO STRICT r FROM safety_reports WHERE id=ticket AND reviewed_at IS NULL FOR UPDATE;
 IF decision IS NULL OR decision NOT IN ('DISMISSED','REMOVED_PHOTO','ACTION_TAKEN') THEN
   RAISE EXCEPTION 'Unknown decision';
 END IF;
 IF decision='REMOVED_PHOTO' THEN
   DELETE FROM resource_photos WHERE organization_id=r.organization_id AND updated_at=expected_photo
    AND updated_at<=r.created_at AND ((r.kind='PLAYER' AND player_id=r.target)
      OR (r.kind='TEAM' AND team_id=r.target) OR (r.kind='VENUE' AND venue_id=r.target));
   IF NOT FOUND THEN RAISE EXCEPTION 'Photo changed or unavailable. Review again'; END IF;
 END IF;
 UPDATE safety_reports SET resolution=decision,reviewed_at=clock_timestamp() WHERE id=ticket;
 INSERT INTO audit_events(id,action,resource_type,resource_id) VALUES(gen_random_uuid(),'MODERATION_'||decision,'REPORT',ticket);
END $$;
REVOKE ALL ON FUNCTION resolve_safety_report(uuid,text,timestamptz) FROM PUBLIC;

-- Run with application writers stopped after operator review. No automatic deletion on deployment.
CREATE FUNCTION erase_requested_account(subject uuid, expected_request timestamptz)
RETURNS void LANGUAGE plpgsql SECURITY INVOKER SET search_path=pg_catalog,public AS $$
DECLARE alias_id text := replace(gen_random_uuid()::text,'-','');
BEGIN
 PERFORM 1 FROM users WHERE id=subject AND status<>'DELETED' FOR UPDATE;
 IF NOT FOUND THEN RAISE EXCEPTION 'Account unavailable'; END IF;
 PERFORM 1 FROM deletion_requests WHERE user_id=subject AND requested_at=expected_request FOR UPDATE;
 IF NOT FOUND THEN RAISE EXCEPTION 'No matching deletion request'; END IF;
 IF EXISTS (SELECT 1 FROM organization_memberships WHERE user_id=subject AND role='OWNER') THEN
   RAISE EXCEPTION 'Transfer club ownership first';
 END IF;
 IF EXISTS (SELECT 1 FROM scoring_device_leases l JOIN user_sessions s ON s.id=l.session_id
    JOIN matches m ON m.id=l.match_id WHERE s.user_id=subject AND m.status NOT IN
    ('COMPLETED','ABANDONED','CANCELLED','CORRECTED_FINALIZED')) THEN
    RAISE EXCEPTION 'Hand off live scoring first';
 END IF;

 DELETE FROM refresh_tokens WHERE session_id IN (SELECT id FROM user_sessions WHERE user_id=subject);
 DELETE FROM scoring_device_leases WHERE session_id IN (SELECT id FROM user_sessions WHERE user_id=subject);
 UPDATE user_sessions SET revoked_at=coalesce(revoked_at,now()),device_label=NULL,
   access_token_hash=NULL,access_expires_at=NULL WHERE user_id=subject;
 DELETE FROM user_sessions s WHERE s.user_id=subject AND NOT EXISTS(SELECT 1 FROM scoring_events e WHERE e.session_id=s.id);
 DELETE FROM identity_mail_jobs WHERE user_id=subject;
 DELETE FROM account_tokens WHERE user_id=subject;
 DELETE FROM credentials WHERE user_id=subject;
 DELETE FROM community_acceptances WHERE user_id=subject;
 DELETE FROM notifications WHERE user_id=subject OR (kind='INVITATION' AND resource_id IN
   (SELECT id FROM organization_invitations WHERE invited_by=subject));
 DELETE FROM notification_preferences WHERE user_id=subject;
 DELETE FROM followed_matches WHERE user_id=subject;
 DELETE FROM invitation_blocks WHERE recipient=subject OR sender=subject;
 DELETE FROM organization_invitations WHERE invited_by=subject OR invited_user_id=subject;
 DELETE FROM resource_photos WHERE user_id=subject OR player_id IN (SELECT id FROM players WHERE user_id=subject);
 UPDATE players SET user_id=NULL,display_name='Former player' WHERE user_id=subject;
 DELETE FROM player_claims WHERE claimant_id=subject;
 UPDATE player_claims SET review_note=NULL WHERE reviewed_by=subject;
 DELETE FROM team_roles WHERE user_id=subject;
 DELETE FROM match_officials WHERE user_id=subject;
 DELETE FROM organization_memberships WHERE user_id=subject;
 UPDATE users SET email='removed-'||alias_id||'@invalid.invalid',username='removed_'||alias_id,
   display_name='Deleted account',bio='',preferred_theme='SYSTEM',email_verified_at=NULL,status='DELETED',
   updated_at=now(),version=version+1 WHERE id=subject;
 DELETE FROM deletion_requests WHERE user_id=subject;
 INSERT INTO audit_events(id,action,resource_type,resource_id) VALUES(gen_random_uuid(),'ACCOUNT_ERASED','USER',subject);
END $$;
REVOKE ALL ON FUNCTION erase_requested_account(uuid,timestamptz) FROM PUBLIC;
