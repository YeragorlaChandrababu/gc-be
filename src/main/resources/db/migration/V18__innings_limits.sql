ALTER TABLE matches
 ADD COLUMN max_bowler_overs integer NOT NULL DEFAULT 0 CHECK(max_bowler_overs BETWEEN 0 AND overs AND (max_bowler_overs=0 OR max_bowler_overs*team_size>=overs)),
 ADD COLUMN retire_at integer NOT NULL DEFAULT 0 CHECK(retire_at BETWEEN 0 AND 999);
ALTER TABLE tournaments
 ADD COLUMN max_bowler_overs integer NOT NULL DEFAULT 0 CHECK(max_bowler_overs BETWEEN 0 AND overs AND (max_bowler_overs=0 OR max_bowler_overs*team_size>=overs)),
 ADD COLUMN retire_at integer NOT NULL DEFAULT 0 CHECK(retire_at BETWEEN 0 AND 999);
