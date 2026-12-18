ALTER TABLE user_sessions ADD COLUMN access_token_hash bytea UNIQUE;
ALTER TABLE user_sessions ADD COLUMN access_expires_at timestamptz;
CREATE TABLE identity_mail_jobs (
    id uuid PRIMARY KEY,
    user_id uuid NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    purpose varchar(32) NOT NULL CHECK (purpose IN ('EMAIL_VERIFICATION','PASSWORD_RESET')),
    attempts integer NOT NULL DEFAULT 0,
    available_at timestamptz NOT NULL DEFAULT now(),
    UNIQUE (user_id, purpose)
);
CREATE INDEX identity_mail_jobs_due_idx ON identity_mail_jobs(available_at);
CREATE TABLE auth_rate_windows (
    subject_hash bytea NOT NULL,
    bucket bigint NOT NULL,
    hits integer NOT NULL,
    PRIMARY KEY (subject_hash, bucket)
);
CREATE INDEX auth_rate_windows_bucket_idx ON auth_rate_windows(bucket);
