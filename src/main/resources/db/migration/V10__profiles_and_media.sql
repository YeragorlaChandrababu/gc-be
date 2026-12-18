ALTER TABLE users ADD COLUMN bio varchar(500) NOT NULL DEFAULT '';
ALTER TABLE users ADD COLUMN preferred_theme varchar(12) NOT NULL DEFAULT 'SYSTEM' CHECK(preferred_theme IN ('SYSTEM','LIGHT','DARK'));
CREATE TABLE resource_photos (
 id uuid PRIMARY KEY, organization_id uuid REFERENCES organizations(id), user_id uuid REFERENCES users(id),
 player_id uuid, team_id uuid, venue_id uuid,
 image bytea NOT NULL CHECK(octet_length(image) BETWEEN 1 AND 2097152),
 width integer NOT NULL CHECK(width BETWEEN 1 AND 1024),
 height integer NOT NULL CHECK(height BETWEEN 1 AND 1024),
 uploaded_by uuid NOT NULL REFERENCES users(id), updated_at timestamptz NOT NULL DEFAULT now(),
 FOREIGN KEY(organization_id,player_id) REFERENCES players(organization_id,id),
 FOREIGN KEY(organization_id,team_id) REFERENCES teams(organization_id,id),
 FOREIGN KEY(organization_id,venue_id) REFERENCES venues(organization_id,id),
 CHECK((user_id IS NOT NULL AND organization_id IS NULL AND num_nonnulls(player_id,team_id,venue_id)=0)
 OR (user_id IS NULL AND organization_id IS NOT NULL AND num_nonnulls(player_id,team_id,venue_id)=1)),
 UNIQUE(user_id), UNIQUE(player_id), UNIQUE(team_id), UNIQUE(venue_id)
);
CREATE INDEX resource_photos_org_idx ON resource_photos(organization_id);
