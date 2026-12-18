ALTER TABLE venues ADD UNIQUE(organization_id,id);
CREATE TABLE team_roles (
 organization_id uuid NOT NULL, team_id uuid NOT NULL, user_id uuid NOT NULL,
 role varchar(20) NOT NULL CHECK(role IN ('MANAGER','COACH','CAPTAIN','VICE_CAPTAIN')),
 PRIMARY KEY(team_id,user_id,role),
 FOREIGN KEY(organization_id,team_id) REFERENCES teams(organization_id,id),
 FOREIGN KEY(organization_id,user_id) REFERENCES organization_memberships(organization_id,user_id)
);
CREATE UNIQUE INDEX team_single_leadership ON team_roles(team_id,role) WHERE role IN ('CAPTAIN','VICE_CAPTAIN');
CREATE TABLE squads (
 id uuid PRIMARY KEY, organization_id uuid NOT NULL, team_id uuid NOT NULL, name varchar(120) NOT NULL,
 season varchar(80) NOT NULL DEFAULT '', created_at timestamptz NOT NULL DEFAULT now(),
 UNIQUE(organization_id,id), UNIQUE(organization_id,team_id,id),
 FOREIGN KEY(organization_id,team_id) REFERENCES teams(organization_id,id)
);
CREATE UNIQUE INDEX squad_name_season ON squads(team_id,lower(name),lower(season));
CREATE TABLE squad_members (
 organization_id uuid NOT NULL, squad_id uuid NOT NULL, player_id uuid NOT NULL,
 PRIMARY KEY(squad_id,player_id),
 FOREIGN KEY(organization_id,squad_id) REFERENCES squads(organization_id,id),
 FOREIGN KEY(organization_id,player_id) REFERENCES players(organization_id,id)
);
CREATE TABLE matches (
 id uuid PRIMARY KEY, organization_id uuid NOT NULL, home_team_id uuid NOT NULL, away_team_id uuid NOT NULL,
 venue_id uuid NOT NULL, home_squad_id uuid, away_squad_id uuid, kind varchar(20) NOT NULL CHECK(kind IN ('FRIENDLY','PRACTICE')),
 format varchar(20) NOT NULL CHECK(format IN ('T5','T10','T20','ODI','CUSTOM')),
 overs integer NOT NULL CHECK(overs BETWEEN 1 AND 50), team_size integer NOT NULL CHECK(team_size BETWEEN 2 AND 11),
 rules_version integer NOT NULL DEFAULT 1, scheduled_start timestamptz NOT NULL, scheduled_end timestamptz NOT NULL,
 status varchar(32) NOT NULL DEFAULT 'SCHEDULED' CHECK(status IN ('SCHEDULED','READY','TOSS_COMPLETED','IN_PROGRESS','INNINGS_BREAK','SUSPENDED','AWAITING_RESULT_APPROVAL','COMPLETED','ABANDONED','CANCELLED','DISPUTED','CORRECTED_FINALIZED')),
 toss_winner_id uuid, toss_decision varchar(8) CHECK(toss_decision IN ('BAT','FIELD')),
 created_by uuid NOT NULL REFERENCES users(id), created_at timestamptz NOT NULL DEFAULT now(), revision bigint NOT NULL DEFAULT 0,
 UNIQUE(organization_id,id),
 FOREIGN KEY(organization_id,home_team_id) REFERENCES teams(organization_id,id),
 FOREIGN KEY(organization_id,away_team_id) REFERENCES teams(organization_id,id),
 FOREIGN KEY(organization_id,venue_id) REFERENCES venues(organization_id,id),
 FOREIGN KEY(organization_id,home_team_id,home_squad_id) REFERENCES squads(organization_id,team_id,id),
 FOREIGN KEY(organization_id,away_team_id,away_squad_id) REFERENCES squads(organization_id,team_id,id),
 CHECK(home_team_id<>away_team_id), CHECK(scheduled_end>scheduled_start),
 CHECK(toss_winner_id IS NULL OR toss_winner_id IN (home_team_id,away_team_id)),
 CHECK((toss_winner_id IS NULL)=(toss_decision IS NULL))
);
CREATE INDEX matches_org_schedule ON matches(organization_id,scheduled_start);
CREATE INDEX matches_venue_schedule ON matches(venue_id,scheduled_start);
CREATE TABLE match_lineups (
 organization_id uuid NOT NULL, match_id uuid NOT NULL, team_id uuid NOT NULL, player_id uuid NOT NULL,
 selection varchar(12) NOT NULL CHECK(selection IN ('PLAYING','SUBSTITUTE')),
 captain boolean NOT NULL DEFAULT false, vice_captain boolean NOT NULL DEFAULT false,
 PRIMARY KEY(match_id,player_id),
 FOREIGN KEY(organization_id,match_id) REFERENCES matches(organization_id,id),
 FOREIGN KEY(organization_id,team_id) REFERENCES teams(organization_id,id),
 FOREIGN KEY(organization_id,player_id) REFERENCES players(organization_id,id),
 CHECK(NOT (captain AND vice_captain)), CHECK(selection='PLAYING' OR NOT (captain OR vice_captain))
);
CREATE UNIQUE INDEX match_captain ON match_lineups(match_id,team_id) WHERE captain;
CREATE UNIQUE INDEX match_vice_captain ON match_lineups(match_id,team_id) WHERE vice_captain;
CREATE TABLE match_officials (
 organization_id uuid NOT NULL, match_id uuid NOT NULL, user_id uuid NOT NULL,
 role varchar(20) NOT NULL CHECK(role IN ('SCORER','UMPIRE','REFEREE','COMMENTATOR')),
 PRIMARY KEY(match_id,user_id,role),
 FOREIGN KEY(organization_id,match_id) REFERENCES matches(organization_id,id),
 FOREIGN KEY(organization_id,user_id) REFERENCES organization_memberships(organization_id,user_id)
);
CREATE UNIQUE INDEX match_one_scorer ON match_officials(match_id) WHERE role='SCORER';
CREATE TABLE match_status_history (
 id uuid PRIMARY KEY, match_id uuid NOT NULL REFERENCES matches(id), actor_id uuid NOT NULL REFERENCES users(id),
 old_status varchar(32), new_status varchar(32) NOT NULL, reason varchar(500), occurred_at timestamptz NOT NULL DEFAULT now()
);
