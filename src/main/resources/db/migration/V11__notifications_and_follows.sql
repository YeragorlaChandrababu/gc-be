CREATE TABLE notification_preferences (
 user_id uuid PRIMARY KEY REFERENCES users(id), invitations boolean NOT NULL DEFAULT true,
 claims boolean NOT NULL DEFAULT true, match_results boolean NOT NULL DEFAULT true
);
CREATE TABLE followed_matches (
 user_id uuid NOT NULL REFERENCES users(id), match_id uuid NOT NULL REFERENCES matches(id),
 created_at timestamptz NOT NULL DEFAULT now(), PRIMARY KEY(user_id,match_id)
);
CREATE INDEX followed_matches_match ON followed_matches(match_id);
CREATE TABLE notifications (
 id uuid PRIMARY KEY DEFAULT gen_random_uuid(), user_id uuid NOT NULL REFERENCES users(id),
 kind varchar(32) NOT NULL CHECK(kind IN ('INVITATION','CLAIM_REVIEW','MATCH_RESULT')),
 resource_id uuid NOT NULL, created_at timestamptz NOT NULL DEFAULT now(), read_at timestamptz,
 UNIQUE(user_id,kind,resource_id)
);
CREATE INDEX notifications_user_time ON notifications(user_id,created_at DESC,id);
CREATE INDEX notifications_unread ON notifications(user_id) WHERE read_at IS NULL;
CREATE FUNCTION notify_invitation() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
 IF NEW.status='PENDING' THEN
  INSERT INTO notifications(user_id,kind,resource_id)
   SELECT NEW.invited_user_id,'INVITATION',NEW.id
   WHERE COALESCE((SELECT invitations FROM notification_preferences WHERE user_id=NEW.invited_user_id),true)
   ON CONFLICT DO NOTHING;
 END IF;
 RETURN NEW;
END;
$$;
CREATE TRIGGER invitation_notification AFTER INSERT ON organization_invitations FOR EACH ROW EXECUTE FUNCTION notify_invitation();
CREATE FUNCTION notify_claim_review() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
 IF NEW.status IN ('APPROVED','REJECTED') AND OLD.status IS DISTINCT FROM NEW.status THEN
  INSERT INTO notifications(user_id,kind,resource_id)
   SELECT NEW.claimant_id,'CLAIM_REVIEW',NEW.id
   WHERE COALESCE((SELECT claims FROM notification_preferences WHERE user_id=NEW.claimant_id),true)
   ON CONFLICT DO NOTHING;
 END IF;
 RETURN NEW;
END;
$$;
CREATE TRIGGER claim_review_notification AFTER UPDATE OF status ON player_claims FOR EACH ROW EXECUTE FUNCTION notify_claim_review();
CREATE FUNCTION notify_match_result() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
 INSERT INTO notifications(user_id,kind,resource_id)
 SELECT f.user_id,'MATCH_RESULT',NEW.match_id FROM followed_matches f
 JOIN matches m ON m.id=f.match_id JOIN users u ON u.id=f.user_id
 LEFT JOIN notification_preferences p ON p.user_id=f.user_id
 WHERE f.match_id=NEW.match_id AND u.status='ACTIVE' AND COALESCE(p.match_results,true)
 AND (m.visibility='PUBLIC' OR EXISTS(SELECT 1 FROM organization_memberships om WHERE om.organization_id=m.organization_id AND om.user_id=f.user_id))
 ON CONFLICT DO NOTHING;
 RETURN NEW;
END;
$$;
CREATE TRIGGER match_result_notification AFTER INSERT ON match_results FOR EACH ROW EXECUTE FUNCTION notify_match_result();
