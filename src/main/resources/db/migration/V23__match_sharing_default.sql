-- Only preselects the scheduling form. Existing matches and legacy clients stay unchanged.
ALTER TABLE users ADD COLUMN match_sharing_default integer NOT NULL DEFAULT 0
    CHECK (match_sharing_default BETWEEN 0 AND 2);
