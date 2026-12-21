CREATE TABLE club_moderators (
 organization_id uuid NOT NULL, user_id uuid NOT NULL,
 PRIMARY KEY(organization_id,user_id),
 FOREIGN KEY(organization_id,user_id) REFERENCES organization_memberships(organization_id,user_id) ON DELETE CASCADE
);
CREATE INDEX club_moderator_user ON club_moderators(user_id);
CREATE FUNCTION revoke_demoted_moderator() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
 IF NEW.role='MEMBER' THEN
   DELETE FROM club_moderators WHERE organization_id=NEW.organization_id AND user_id=NEW.user_id;
 END IF;
 RETURN NEW;
END $$;
CREATE TRIGGER revoke_moderator AFTER UPDATE OF role ON organization_memberships
 FOR EACH ROW EXECUTE FUNCTION revoke_demoted_moderator();

ALTER TABLE resource_photos ADD COLUMN revision uuid NOT NULL DEFAULT gen_random_uuid();
CREATE FUNCTION rotate_photo_revision() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
 NEW.revision=gen_random_uuid();
 RETURN NEW;
END $$;
CREATE TRIGGER photo_revision BEFORE UPDATE OF image ON resource_photos FOR EACH ROW EXECUTE FUNCTION rotate_photo_revision();
ALTER TABLE safety_reports ADD COLUMN reported_revision uuid;
CREATE FUNCTION capture_report_photo() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
 IF NEW.reason='PHOTO' THEN
   SELECT p.revision INTO NEW.reported_revision FROM resource_photos p
   WHERE p.organization_id=NEW.organization_id AND
     ((NEW.kind='PLAYER' AND p.player_id=NEW.target) OR (NEW.kind='TEAM' AND p.team_id=NEW.target)
       OR (NEW.kind='VENUE' AND p.venue_id=NEW.target));
 END IF;
 RETURN NEW;
END $$;
CREATE TRIGGER capture_report_photo BEFORE INSERT ON safety_reports FOR EACH ROW EXECUTE FUNCTION capture_report_photo();
CREATE INDEX report_club_pending ON safety_reports(organization_id,created_at,id) WHERE reviewed_at IS NULL;
