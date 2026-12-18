CREATE TABLE scoring_device_leases (
 match_id uuid PRIMARY KEY REFERENCES matches(id),
 session_id uuid NOT NULL REFERENCES user_sessions(id),
 generation bigint NOT NULL DEFAULT 1 CHECK(generation>0),
 updated_at timestamptz NOT NULL DEFAULT now()
);
CREATE TABLE score_outbox (
 id uuid PRIMARY KEY,
 match_id uuid NOT NULL REFERENCES matches(id),
 revision bigint NOT NULL,
 created_at timestamptz NOT NULL DEFAULT now(),
 dispatched_at timestamptz,
 UNIQUE(match_id,revision)
);
CREATE INDEX score_outbox_pending ON score_outbox(created_at,id) WHERE dispatched_at IS NULL;
ALTER TABLE matches ADD COLUMN visibility varchar(16) NOT NULL DEFAULT 'PRIVATE'
 CHECK(visibility IN ('PRIVATE','PUBLIC'));
