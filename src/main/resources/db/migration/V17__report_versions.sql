-- A second report about a replacement is distinct, even while the earlier one is open.
DROP INDEX safety_pending;
CREATE UNIQUE INDEX safety_pending ON safety_reports
 (reporter,organization_id,kind,target,reason,reported_revision) NULLS NOT DISTINCT
 WHERE reviewed_at IS NULL;
