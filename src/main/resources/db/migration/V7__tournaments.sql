ALTER TABLE matches DROP CONSTRAINT matches_kind_check;
ALTER TABLE matches ADD CONSTRAINT matches_kind_check CHECK(kind IN ('FRIENDLY','PRACTICE','TOURNAMENT'));
CREATE TABLE tournaments (
 id uuid PRIMARY KEY, organization_id uuid NOT NULL REFERENCES organizations(id),
 name varchar(120) NOT NULL, season varchar(80) NOT NULL DEFAULT '',
 competition_type varchar(24) NOT NULL CHECK(competition_type IN ('ROUND_ROBIN','GROUP_LEAGUE','KNOCKOUT')),
 format varchar(20) NOT NULL CHECK(format IN ('T5','T10','T20','ODI','CUSTOM')),
 overs integer NOT NULL CHECK(overs BETWEEN 1 AND 50), team_size integer NOT NULL CHECK(team_size BETWEEN 2 AND 11),
 win_points integer NOT NULL CHECK(win_points BETWEEN 1 AND 10), tie_points integer NOT NULL CHECK(tie_points BETWEEN 0 AND win_points),
 group_count integer NOT NULL CHECK(group_count BETWEEN 1 AND 8),
 status varchar(24) NOT NULL DEFAULT 'REGISTRATION' CHECK(status IN ('REGISTRATION','IN_PROGRESS','COMPLETED')),
 champion_team_id uuid, created_by uuid NOT NULL REFERENCES users(id), created_at timestamptz NOT NULL DEFAULT now(),
 UNIQUE(organization_id,id),
 FOREIGN KEY(organization_id,champion_team_id) REFERENCES teams(organization_id,id)
);
CREATE INDEX tournaments_org_idx ON tournaments(organization_id,created_at);
CREATE TABLE tournament_entries (
 organization_id uuid NOT NULL, tournament_id uuid NOT NULL, team_id uuid NOT NULL, squad_id uuid NOT NULL,
 seed integer NOT NULL CHECK(seed BETWEEN 1 AND 32), group_number integer NOT NULL CHECK(group_number BETWEEN 1 AND 8),
 status varchar(16) NOT NULL DEFAULT 'PENDING' CHECK(status IN ('PENDING','APPROVED','REJECTED')),
 registered_by uuid NOT NULL REFERENCES users(id), reviewed_by uuid REFERENCES users(id), created_at timestamptz NOT NULL DEFAULT now(),
 PRIMARY KEY(tournament_id,team_id), UNIQUE(organization_id,tournament_id,team_id),
 UNIQUE(tournament_id,seed),
 FOREIGN KEY(organization_id,tournament_id) REFERENCES tournaments(organization_id,id),
 FOREIGN KEY(organization_id,team_id,squad_id) REFERENCES squads(organization_id,team_id,id)
);
CREATE TABLE tournament_players (
 organization_id uuid NOT NULL, tournament_id uuid NOT NULL, team_id uuid NOT NULL, player_id uuid NOT NULL,
 PRIMARY KEY(tournament_id,team_id,player_id), UNIQUE(tournament_id,player_id),
 FOREIGN KEY(organization_id,tournament_id,team_id) REFERENCES tournament_entries(organization_id,tournament_id,team_id),
 FOREIGN KEY(organization_id,player_id) REFERENCES players(organization_id,id)
);
CREATE TABLE tournament_fixtures (
 id uuid PRIMARY KEY, organization_id uuid NOT NULL, tournament_id uuid NOT NULL,
 round_number integer NOT NULL CHECK(round_number>0), slot integer NOT NULL CHECK(slot>0),
 group_number integer NOT NULL CHECK(group_number BETWEEN 1 AND 8),
 home_team_id uuid NOT NULL, away_team_id uuid NOT NULL, current_match_id uuid UNIQUE,
 UNIQUE(tournament_id,round_number,slot), UNIQUE(organization_id,tournament_id,id),
 FOREIGN KEY(organization_id,tournament_id,home_team_id) REFERENCES tournament_entries(organization_id,tournament_id,team_id),
 FOREIGN KEY(organization_id,tournament_id,away_team_id) REFERENCES tournament_entries(organization_id,tournament_id,team_id),
 FOREIGN KEY(organization_id,current_match_id) REFERENCES matches(organization_id,id),
 CHECK(home_team_id<>away_team_id)
);
CREATE TABLE tournament_fixture_matches (
 organization_id uuid NOT NULL, tournament_id uuid NOT NULL, fixture_id uuid NOT NULL, match_id uuid PRIMARY KEY,
 created_at timestamptz NOT NULL DEFAULT now(),
 FOREIGN KEY(organization_id,tournament_id,fixture_id) REFERENCES tournament_fixtures(organization_id,tournament_id,id),
 FOREIGN KEY(organization_id,match_id) REFERENCES matches(organization_id,id)
);
CREATE INDEX tournament_fixture_attempts ON tournament_fixture_matches(fixture_id,created_at);
