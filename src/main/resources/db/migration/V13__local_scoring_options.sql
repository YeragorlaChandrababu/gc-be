ALTER TABLE matches
    ADD COLUMN last_batter boolean NOT NULL DEFAULT false,
    ADD COLUMN consecutive_overs boolean NOT NULL DEFAULT false,
    ADD COLUMN one_tip boolean NOT NULL DEFAULT false,
    ADD CONSTRAINT matches_extra_options CHECK (format='SHORT_PITCH' OR NOT (last_batter OR consecutive_overs OR one_tip));

ALTER TABLE tournaments
    ADD COLUMN last_batter boolean NOT NULL DEFAULT false,
    ADD COLUMN consecutive_overs boolean NOT NULL DEFAULT false,
    ADD COLUMN one_tip boolean NOT NULL DEFAULT false,
    ADD CONSTRAINT tournaments_extra_options CHECK (format='SHORT_PITCH' OR NOT (last_batter OR consecutive_overs OR one_tip));
