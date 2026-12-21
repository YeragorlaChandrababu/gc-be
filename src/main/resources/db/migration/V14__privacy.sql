CREATE TABLE deletion_requests (
 user_id uuid PRIMARY KEY REFERENCES users(id) ON DELETE CASCADE,
 requested_at timestamptz NOT NULL DEFAULT now(),
 source text NOT NULL CHECK(source IN ('APP','WEB'))
);
CREATE TABLE invitation_blocks (
 recipient uuid REFERENCES users(id) ON DELETE CASCADE,
 sender uuid REFERENCES users(id) ON DELETE CASCADE,
 PRIMARY KEY(recipient,sender), CHECK(recipient<>sender)
);
CREATE TABLE safety_reports (
 id uuid PRIMARY KEY, reporter uuid NOT NULL REFERENCES users(id),
 organization_id uuid NOT NULL REFERENCES organizations(id),
 kind text NOT NULL CHECK(kind IN ('MEMBER','TEAM','PLAYER','VENUE')),
 target uuid NOT NULL, reason text NOT NULL CHECK(reason IN ('PHOTO','ABUSE','SPAM','PRIVACY','OTHER')),
 created_at timestamptz NOT NULL DEFAULT now(), reviewed_at timestamptz
);
CREATE UNIQUE INDEX safety_pending ON safety_reports(reporter,organization_id,kind,target,reason) WHERE reviewed_at IS NULL;
