-- Rebuildable read models: finalized matches only, never accumulate mutable counters.
CREATE VIEW finalized_player_matches AS
 SELECT m.organization_id,m.id AS match_id,m.format,m.kind,m.scheduled_start,
        a.tournament_id,l.player_id,l.team_id
 FROM matches m JOIN match_results r ON r.match_id=m.id
 JOIN match_lineups l ON l.match_id=m.id AND l.selection='PLAYING'
 LEFT JOIN tournament_fixture_matches a ON a.match_id=m.id
 WHERE m.status='COMPLETED';
CREATE VIEW finalized_batting AS
 SELECT m.id AS match_id,i.number,(b.key)::uuid AS player_id,
        (b.value->>'runs')::integer AS runs,(b.value->>'balls')::integer AS balls,
        (b.value->>'fours')::integer AS fours,(b.value->>'sixes')::integer AS sixes,
        b.value->>'dismissal' AS dismissal
 FROM matches m JOIN match_results r ON r.match_id=m.id
 JOIN match_innings i ON i.match_id=m.id
 CROSS JOIN LATERAL jsonb_each(i.state->'batting') b
 WHERE m.status='COMPLETED';
CREATE VIEW finalized_bowling AS
 SELECT m.id AS match_id,i.number,(b.key)::uuid AS player_id,
        (b.value->>'balls')::integer AS balls,(b.value->>'runs')::integer AS runs,
        (b.value->>'wickets')::integer AS wickets,(b.value->>'wides')::integer AS wides,
        (b.value->>'noBalls')::integer AS no_balls
 FROM matches m JOIN match_results r ON r.match_id=m.id
 JOIN match_innings i ON i.match_id=m.id
 CROSS JOIN LATERAL jsonb_each(i.state->'bowling') b
 WHERE m.status='COMPLETED';
CREATE INDEX matches_finalized_org_format ON matches(organization_id,format,scheduled_start) WHERE status='COMPLETED';
CREATE INDEX lineups_player_history ON match_lineups(player_id,match_id) WHERE selection='PLAYING';
CREATE TABLE cricket_awards (
 id uuid PRIMARY KEY, organization_id uuid NOT NULL REFERENCES organizations(id),
 match_id uuid, tournament_id uuid, player_id uuid NOT NULL,
 award_type varchar(32) NOT NULL CHECK(award_type IN ('PLAYER_OF_MATCH','PLAYER_OF_TOURNAMENT')),
 reason varchar(500) NOT NULL CHECK(length(trim(reason))>0), awarded_by uuid NOT NULL REFERENCES users(id),
 awarded_at timestamptz NOT NULL DEFAULT now(), revoked_at timestamptz, revoked_by uuid REFERENCES users(id),
 revocation_reason varchar(500),
 FOREIGN KEY(organization_id,match_id) REFERENCES matches(organization_id,id),
 FOREIGN KEY(organization_id,tournament_id) REFERENCES tournaments(organization_id,id),
 FOREIGN KEY(organization_id,player_id) REFERENCES players(organization_id,id),
 CHECK((award_type='PLAYER_OF_MATCH' AND match_id IS NOT NULL AND tournament_id IS NULL)
 OR (award_type='PLAYER_OF_TOURNAMENT' AND tournament_id IS NOT NULL AND match_id IS NULL)),
 CHECK((revoked_at IS NULL AND revoked_by IS NULL AND revocation_reason IS NULL) OR
 (revoked_at IS NOT NULL AND revoked_by IS NOT NULL AND revocation_reason IS NOT NULL))
);
CREATE UNIQUE INDEX award_active_match ON cricket_awards(match_id) WHERE revoked_at IS NULL AND match_id IS NOT NULL;
CREATE UNIQUE INDEX award_active_tournament ON cricket_awards(tournament_id) WHERE revoked_at IS NULL AND tournament_id IS NOT NULL;
ALTER TABLE tournaments ADD COLUMN visibility varchar(16) NOT NULL DEFAULT 'PRIVATE' CHECK(visibility IN ('PRIVATE','PUBLIC'));
