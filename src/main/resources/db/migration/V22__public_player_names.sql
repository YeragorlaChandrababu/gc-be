ALTER TABLE matches ADD COLUMN public_player_names boolean NOT NULL DEFAULT false;
ALTER TABLE matches ADD CONSTRAINT match_public_names_require_public CHECK (NOT public_player_names OR visibility = 'PUBLIC');
