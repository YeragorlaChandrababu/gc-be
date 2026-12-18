ALTER TABLE tournaments DROP CONSTRAINT tournaments_competition_type_check;
ALTER TABLE tournaments ADD CONSTRAINT tournaments_competition_type_check CHECK(competition_type IN ('ROUND_ROBIN','GROUP_LEAGUE','KNOCKOUT','GROUP_KNOCKOUT'));
ALTER TABLE tournaments ADD CONSTRAINT group_knockout_two_groups CHECK(competition_type<>'GROUP_KNOCKOUT' OR group_count=2);
ALTER TABLE tournament_fixtures ADD COLUMN phase varchar(16) NOT NULL DEFAULT 'LEAGUE' CHECK(phase IN ('LEAGUE','KNOCKOUT'));
UPDATE tournament_fixtures f SET phase='KNOCKOUT' FROM tournaments t WHERE f.tournament_id=t.id AND t.competition_type='KNOCKOUT';
