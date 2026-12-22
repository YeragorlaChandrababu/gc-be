-- Keep the last receipt across removal, without retaining the image.
ALTER TABLE users ADD COLUMN portrait_revision bigint NOT NULL DEFAULT 0,
    ADD COLUMN portrait_command uuid,
    ADD COLUMN portrait_fingerprint bytea;
