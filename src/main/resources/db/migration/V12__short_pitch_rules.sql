ALTER TABLE matches
    DROP CONSTRAINT matches_format_check,
    ADD CONSTRAINT matches_format_check CHECK (format IN ('T5','T10','T20','ODI','CUSTOM','SHORT_PITCH')),
    ADD COLUMN six_out boolean NOT NULL DEFAULT false,
    ADD COLUMN wide_run boolean NOT NULL DEFAULT true,
    ADD COLUMN no_ball_run boolean NOT NULL DEFAULT true,
    ADD COLUMN free_hit_enabled boolean NOT NULL DEFAULT true,
    ADD CONSTRAINT matches_local_rules CHECK (format='SHORT_PITCH' OR (NOT six_out AND wide_run AND no_ball_run AND free_hit_enabled));

ALTER TABLE tournaments
    DROP CONSTRAINT tournaments_format_check,
    ADD CONSTRAINT tournaments_format_check CHECK (format IN ('T5','T10','T20','ODI','CUSTOM','SHORT_PITCH')),
    ADD COLUMN six_out boolean NOT NULL DEFAULT false,
    ADD COLUMN wide_run boolean NOT NULL DEFAULT true,
    ADD COLUMN no_ball_run boolean NOT NULL DEFAULT true,
    ADD COLUMN free_hit_enabled boolean NOT NULL DEFAULT true,
    ADD CONSTRAINT tournaments_local_rules CHECK (format='SHORT_PITCH' OR (NOT six_out AND wide_run AND no_ball_run AND free_hit_enabled));
