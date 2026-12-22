CREATE TABLE club_change_receipts(
 organization_id uuid NOT NULL, user_id uuid NOT NULL, command_id uuid NOT NULL,
 fingerprint bytea NOT NULL, result_id uuid NOT NULL, accepted_at timestamptz NOT NULL DEFAULT now(),
 PRIMARY KEY(organization_id,user_id,command_id),
 FOREIGN KEY(organization_id,user_id) REFERENCES organization_memberships(organization_id,user_id) ON DELETE CASCADE
);
