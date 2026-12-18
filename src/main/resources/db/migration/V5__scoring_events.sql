CREATE TABLE scoring_events (
 match_id uuid NOT NULL REFERENCES matches(id), event_id uuid NOT NULL,
 revision bigint NOT NULL CHECK(revision>0), innings_number integer NOT NULL CHECK(innings_number IN (1,2)),
 kind varchar(20) NOT NULL CHECK(kind IN ('START','DELIVERY','UNDO','APPROVE')),
 request jsonb NOT NULL, state_after jsonb NOT NULL,
 actor_id uuid NOT NULL REFERENCES users(id), session_id uuid NOT NULL REFERENCES user_sessions(id),
 reverses_event_id uuid, created_at timestamptz NOT NULL DEFAULT now(),
 PRIMARY KEY(match_id,event_id), UNIQUE(match_id,revision),
 FOREIGN KEY(match_id,reverses_event_id) REFERENCES scoring_events(match_id,event_id),
 CHECK((kind='UNDO')=(reverses_event_id IS NOT NULL))
);
CREATE UNIQUE INDEX scoring_undo_once ON scoring_events(match_id,reverses_event_id) WHERE reverses_event_id IS NOT NULL;
CREATE INDEX scoring_match_innings ON scoring_events(match_id,innings_number,revision);
CREATE TABLE match_innings (
 match_id uuid NOT NULL REFERENCES matches(id), number integer NOT NULL CHECK(number IN (1,2)),
 state jsonb NOT NULL, PRIMARY KEY(match_id,number)
);
CREATE TABLE match_results (
 match_id uuid PRIMARY KEY REFERENCES matches(id), outcome varchar(8) NOT NULL CHECK(outcome IN ('WIN','TIE')),
 winner_team_id uuid REFERENCES teams(id), margin integer NOT NULL CHECK(margin>=0), margin_unit varchar(8),
 approved_by uuid NOT NULL REFERENCES users(id), approved_at timestamptz NOT NULL DEFAULT now(),
 CHECK((outcome='TIE' AND winner_team_id IS NULL AND margin=0 AND margin_unit IS NULL) OR
       (outcome='WIN' AND winner_team_id IS NOT NULL AND margin>0 AND margin_unit IN ('RUNS','WICKETS')))
);
CREATE FUNCTION reject_scoring_event_mutation() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
 RAISE EXCEPTION 'Scoring events are append-only';
END;
$$;
CREATE TRIGGER scoring_events_immutable BEFORE UPDATE OR DELETE ON scoring_events
 FOR EACH ROW EXECUTE FUNCTION reject_scoring_event_mutation();
