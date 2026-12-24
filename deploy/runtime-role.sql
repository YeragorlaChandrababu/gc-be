-- Apply as the database owner after migrations. No credentials in this file.
BEGIN;
SET LOCAL search_path = pg_catalog, public;
CREATE ROLE gc_application NOLOGIN NOSUPERUSER NOCREATEDB NOCREATEROLE NOREPLICATION NOBYPASSRLS;
GRANT CONNECT ON DATABASE gullycricket TO gc_application;
GRANT USAGE ON SCHEMA public TO gc_application;
GRANT SELECT ON audit_events, team_roles, squads, squad_members, matches, match_lineups, match_officials, match_status_history, club_change_receipts, organizations, organization_memberships, organization_invitations, players, player_claims, teams, team_memberships, venues, auth_rate_windows, users, credentials, community_acceptances, identity_mail_jobs, user_sessions, refresh_tokens, account_tokens, resource_photos, notification_preferences, followed_matches, invitation_blocks, safety_reports, deletion_requests, scoring_events, match_innings, score_outbox, match_results, scoring_device_leases, cricket_awards, tournaments, tournament_entries, tournament_fixtures, tournament_players, tournament_fixture_matches, notifications, club_moderators,
  finalized_player_matches, finalized_batting, finalized_bowling, match_list_results TO gc_application;
GRANT INSERT ON audit_events, team_roles, squads, squad_members, matches, match_lineups, match_officials, match_status_history, club_change_receipts, organizations, organization_memberships, organization_invitations, players, player_claims, teams, team_memberships, venues, auth_rate_windows, users, credentials, community_acceptances, identity_mail_jobs, user_sessions, refresh_tokens, account_tokens, resource_photos, notification_preferences, followed_matches, invitation_blocks, safety_reports, deletion_requests, scoring_events, match_innings, score_outbox, match_results, scoring_device_leases, cricket_awards, tournaments, tournament_entries, tournament_fixtures, tournament_players, tournament_fixture_matches, notifications TO gc_application;
GRANT UPDATE ON team_roles, squads, squad_members, matches, match_lineups, match_officials, organizations, organization_memberships, organization_invitations, players, player_claims, teams, team_memberships, venues, auth_rate_windows, users, credentials, community_acceptances, identity_mail_jobs, user_sessions, refresh_tokens, account_tokens, resource_photos, notification_preferences, followed_matches, invitation_blocks, safety_reports, deletion_requests, match_innings, score_outbox, match_results, scoring_device_leases, cricket_awards, tournaments, tournament_entries, tournament_fixtures, tournament_players, tournament_fixture_matches, notifications TO gc_application;
GRANT DELETE ON team_roles, squad_members, match_lineups, match_officials, auth_rate_windows, identity_mail_jobs, account_tokens, resource_photos, followed_matches, invitation_blocks, score_outbox, club_moderators TO gc_application;
DO $$
BEGIN
  IF has_schema_privilege('gc_application','public','CREATE')
    OR has_table_privilege('gc_application','public.flyway_schema_history','UPDATE')
    OR has_table_privilege('gc_application','public.scoring_events','DELETE')
    OR has_table_privilege('gc_application','public.audit_events','UPDATE')
    OR has_function_privilege('gc_application','public.erase_requested_account(uuid,timestamptz)','EXECUTE')
  THEN RAISE EXCEPTION 'Unexpected runtime privileges'; END IF;
END $$;
COMMIT;
