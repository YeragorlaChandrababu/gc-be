-- For display only. Standings and career statistics still require an approved match_results row.
CREATE VIEW match_list_results AS
 SELECT match_id,outcome,winner_team_id,margin,margin_unit FROM match_results
 UNION ALL
 SELECT id,CASE WHEN chase=defend THEN 'TIE' ELSE 'WIN' END,
        CASE WHEN chase>defend THEN chasing WHEN chase<defend THEN defending END,
        CASE WHEN chase>defend THEN remaining ELSE defend-chase END,
        CASE WHEN chase>defend THEN 'WICKETS' WHEN chase<defend THEN 'RUNS' END
 FROM (
   SELECT m.id,(a.state->>'runs')::int AS defend,(b.state->>'runs')::int AS chase,
          (a.state->>'battingTeam')::uuid AS defending,(b.state->>'battingTeam')::uuid AS chasing,
          m.team_size - (CASE WHEN m.last_batter THEN 0 ELSE 1 END) - (b.state->>'wickets')::int AS remaining
   FROM matches m JOIN match_innings a ON a.match_id=m.id AND a.number=1
   JOIN match_innings b ON b.match_id=m.id AND b.number=2
   WHERE m.status='AWAITING_RESULT_APPROVAL'
     AND (a.state->>'complete')::boolean AND (b.state->>'complete')::boolean
     AND (b.state->>'target')::int=(a.state->>'runs')::int+1
     AND NOT EXISTS(SELECT 1 FROM match_results approved WHERE approved.match_id=m.id)
 ) innings;
