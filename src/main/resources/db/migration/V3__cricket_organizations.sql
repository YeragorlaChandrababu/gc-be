CREATE TABLE organizations (
 id uuid PRIMARY KEY, name varchar(120) NOT NULL, kind varchar(32) NOT NULL,
 description varchar(1000) NOT NULL DEFAULT '', created_by uuid NOT NULL REFERENCES users(id),
 created_at timestamptz NOT NULL DEFAULT now(),
 CHECK (kind IN ('CLUB','ACADEMY','ASSOCIATION','CORPORATE','LOCAL_GROUP','ORGANIZER','INDEPENDENT_TEAM'))
);
CREATE TABLE organization_memberships (
 organization_id uuid NOT NULL REFERENCES organizations(id), user_id uuid NOT NULL REFERENCES users(id),
 role varchar(16) NOT NULL CHECK (role IN ('OWNER','ADMIN','MEMBER')),
 joined_at timestamptz NOT NULL DEFAULT now(), PRIMARY KEY (organization_id,user_id)
);
CREATE UNIQUE INDEX organization_one_owner ON organization_memberships(organization_id) WHERE role='OWNER';
CREATE INDEX organization_memberships_user ON organization_memberships(user_id);
CREATE TABLE organization_invitations (
 id uuid PRIMARY KEY, organization_id uuid NOT NULL REFERENCES organizations(id), invited_user_id uuid NOT NULL REFERENCES users(id),
 invited_by uuid NOT NULL REFERENCES users(id), role varchar(16) NOT NULL CHECK(role IN ('ADMIN','MEMBER')),
 status varchar(16) NOT NULL DEFAULT 'PENDING' CHECK(status IN ('PENDING','ACCEPTED','DECLINED','EXPIRED','REVOKED')),
 created_at timestamptz NOT NULL DEFAULT now(), expires_at timestamptz NOT NULL DEFAULT now()+interval '7 days',
 decided_at timestamptz
);
CREATE UNIQUE INDEX org_pending_invitation ON organization_invitations(organization_id,invited_user_id) WHERE status='PENDING';
CREATE INDEX org_invited_user ON organization_invitations(invited_user_id,status);
CREATE TABLE players (
 id uuid PRIMARY KEY, organization_id uuid NOT NULL REFERENCES organizations(id), display_name varchar(120) NOT NULL,
 user_id uuid UNIQUE REFERENCES users(id), batting_style varchar(20) NOT NULL, bowling_style varchar(32) NOT NULL,
 playing_role varchar(24) NOT NULL, created_by uuid NOT NULL REFERENCES users(id), created_at timestamptz NOT NULL DEFAULT now(),
 UNIQUE(organization_id,id),
 CHECK(batting_style IN ('RIGHT_HAND','LEFT_HAND','UNSPECIFIED')),
 CHECK(bowling_style IN ('RIGHT_FAST','LEFT_FAST','RIGHT_MEDIUM','LEFT_MEDIUM','OFF_SPIN','LEG_SPIN','LEFT_ORTHODOX','LEFT_WRIST_SPIN','NONE','UNSPECIFIED')),
 CHECK(playing_role IN ('BATTER','BOWLER','ALL_ROUNDER','WICKETKEEPER','UNSPECIFIED'))
);
CREATE TABLE player_claims (
 id uuid PRIMARY KEY, organization_id uuid NOT NULL, player_id uuid NOT NULL, claimant_id uuid NOT NULL REFERENCES users(id),
 status varchar(16) NOT NULL DEFAULT 'PENDING' CHECK(status IN ('PENDING','APPROVED','REJECTED','CANCELLED')),
 requested_at timestamptz NOT NULL DEFAULT now(), reviewed_at timestamptz, reviewed_by uuid REFERENCES users(id),
 review_note varchar(500),
 FOREIGN KEY(organization_id,player_id) REFERENCES players(organization_id,id)
);
CREATE UNIQUE INDEX player_pending_claim ON player_claims(player_id,claimant_id) WHERE status='PENDING';
CREATE TABLE teams (
 id uuid PRIMARY KEY, organization_id uuid NOT NULL REFERENCES organizations(id), name varchar(120) NOT NULL,
 description varchar(1000) NOT NULL DEFAULT '', created_at timestamptz NOT NULL DEFAULT now(), UNIQUE(organization_id,id)
);
CREATE UNIQUE INDEX teams_org_name ON teams(organization_id,lower(name));
CREATE TABLE team_memberships (
 id uuid PRIMARY KEY, organization_id uuid NOT NULL, team_id uuid NOT NULL, player_id uuid NOT NULL,
 jersey_number integer CHECK(jersey_number BETWEEN 0 AND 999), joined_at timestamptz NOT NULL DEFAULT now(), left_at timestamptz,
 FOREIGN KEY(organization_id,team_id) REFERENCES teams(organization_id,id),
 FOREIGN KEY(organization_id,player_id) REFERENCES players(organization_id,id),
 CHECK(left_at IS NULL OR left_at>=joined_at)
);
CREATE UNIQUE INDEX team_active_player ON team_memberships(team_id,player_id) WHERE left_at IS NULL;
CREATE UNIQUE INDEX team_active_jersey ON team_memberships(team_id,jersey_number) WHERE left_at IS NULL AND jersey_number IS NOT NULL;
CREATE TABLE venues (
 id uuid PRIMARY KEY, organization_id uuid NOT NULL REFERENCES organizations(id), name varchar(120) NOT NULL,
 address varchar(500) NOT NULL DEFAULT '', surface varchar(32) NOT NULL,
 created_at timestamptz NOT NULL DEFAULT now(),
 CHECK(surface IN ('TURF','MATTING','CONCRETE','ARTIFICIAL','OTHER','UNSPECIFIED'))
);
CREATE INDEX players_org_idx ON players(organization_id);
CREATE INDEX claims_org_idx ON player_claims(organization_id,status);
CREATE INDEX teams_org_idx ON teams(organization_id);
CREATE INDEX venues_org_idx ON venues(organization_id);
