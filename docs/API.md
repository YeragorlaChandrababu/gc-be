# Identity endpoints (v1)
All paths below are prefixed /api/v1. JSON request bodies; HTTPS required in production. Use Authorization: Bearer <accessToken> for protected routes. Never log tokens or passwords.
| Method | Path | Body / result |
| --- | --- | --- |
| POST | /auth/register | username,email,displayName,password; 202 |
| POST | /auth/verify-email | token; 200 or 400 |
| POST | /auth/resend-verification | email; 202 |
| POST | /auth/login | identifier,password,optional deviceLabel; token pair or 401 |
| POST | /auth/refresh | token (refresh token); token pair or 401 |
| POST | /auth/forgot-password | email; 202 |
| POST | /auth/reset-password | token,password; 200 or 400 |
| GET | /users/me | bearer; own profile |
| GET | /sessions | bearer; own active sessions |
| POST | /auth/logout | bearer; 204 |
| DELETE | /sessions/{id} | bearer; 204 |
| DELETE | /sessions | bearer; 204 |
Token response: accessToken,refreshToken,expiresIn (seconds),tokenType. Errors include code for authentication failures and rate limiting (429). Validation uses Spring HTTP 400 responses. Treat 202 as generic; it does not confirm an account exists. OpenAPI definition and unified validation errors remain pending.

## Organization cricket operations
All require bearer authentication. Paths are relative to /api/v1. For lists, limit defaults to 50 (1–100), offset defaults to 0 (0–100000).
| Method | Path | Body or scope |
|---|---|---|
| POST | /organizations | name,kind,description; creates owner |
| GET | /organizations | caller's organizations |
| GET | /organizations/{org}/members | member |
| POST | /organizations/{org}/invitations | userId,role; admin/owner; owner only for ADMIN |
| GET | /organization-invitations | own pending invitations |
| POST | /organization-invitations/{id}/decision | accept boolean; intended recipient |
| PUT | /organizations/{org}/members/{user}/role | role; owner only |
| POST | /organizations/{org}/transfer-owner | userId; active member, owner only |
| POST | /organizations/{org}/players | displayName,battingStyle,bowlingStyle,playingRole |
| GET | /organizations/{org}/players | member |
| POST | /organizations/{org}/players/{player}/claims | member requests own claim |
| GET | /organizations/{org}/player-claims | own claims or admin review queue |
| POST | /organizations/{org}/player-claims/{id}/review | approve,note; different admin or owner |
| POST | /organizations/{org}/teams | name,description |
| GET | /organizations/{org}/teams | member |
| POST | /organizations/{org}/teams/{team}/roster | playerId,jerseyNumber optional |
| GET | /organizations/{org}/teams/{team}/roster | member; includes history |
| DELETE | /organizations/{org}/teams/{team}/roster/{id} | close active membership |
| POST | /organizations/{org}/venues | name,address,surface |
| GET | /organizations/{org}/venues | member |
Creation endpoints return 201 with id. Decisions and role changes return 204. Unauthorized cross-organization resources return 404; insufficient role 403; conflicting state 409. Enum values in CricketModels.kt. Team, player and venue creation requires admin or owner.

## Team delegation and match setup
Prefix /api/v1/organizations/{org}; bearer authentication. Team roles: MANAGER, COACH, CAPTAIN, VICE_CAPTAIN. Match officials: SCORER, UMPIRE, REFEREE, COMMENTATOR.
| Method | Path | Body |
|---|---|---|
| GET/POST | /teams/{team}/roles | POST userId,role |
| DELETE | /teams/{team}/roles/{user}/{role} | none |
| GET/POST | /teams/{team}/squads | POST name,season |
| GET/PUT | /teams/{team}/squads/{id}/players | PUT playerIds array |
| GET/POST | /matches | POST homeTeamId,awayTeamId,venueId,optional homeSquadId/awaySquadId,kind,format,overs,teamSize,scheduledStart,scheduledEnd |
| GET | /matches/{id} | none |
| GET | /matches/{id}/lineups | none |
| PUT | /matches/{id}/lineups/{team} | playing,substitutes arrays of UUIDs,captainId,optional viceCaptainId |
| GET/POST | /matches/{id}/officials | POST userId,role |
| DELETE | /matches/{id}/officials/{user}/{role} | none |
| POST | /matches/{id}/ready | none |
| POST | /matches/{id}/toss | winnerTeamId,decision BAT or FIELD |
| POST | /matches/{id}/cancel | reason |
Dates use ISO-8601 UTC instants. Match format T5/T10/T20/ODI fixes overs; CUSTOM allows 1–50. This is limited-overs setup, not a full playing-conditions implementation. Scheduling currently supports FRIENDLY/PRACTICE. Matches lists paginated; squads limited to 100 pending full pagination. Scoring and result finalization not exposed.

## Scoring (rules version 1)
Prefix /api/v1/organizations/{org}/matches/{id}. All requests require bearer authentication. Assigned scorer alone records scoring operations; organization admin, owner, assigned referee or umpire can approve the result.
| Method | Path | Body |
|---|---|---|
| GET | /scorecard | none |
| GET | /events | after revision (default 0), limit (1–100) |
| POST | /innings/start | eventId,expectedRevision,striker,nonStriker |
| POST | /events | eventId,expectedRevision,delivery |
| POST | /events/undo | eventId,expectedRevision,reason |
| POST | /result/approve | eventId,expectedRevision |
Delivery: bowler UUID, type LEGAL/WIDE/NO_BALL, runKind BAT/BYE/LEG_BYE/WIDE, runs excluding the automatic one-run wide/no-ball penalty, boundary boolean, optional dismissal/dismissed/nextBatter. Example delivery object: {"bowler":"<uuid>","type":"LEGAL","runKind":"BAT","runs":4,"boundary":true}.
Each write returns eventId, acceptedRevision and current scorecard. Retrying exactly the same event ID and body returns the original accepted revision and latest scorecard. Different payload for an existing ID or stale revision returns 409. Events are append-only. Undo appends a compensating event for the latest un-reversed delivery in the current innings, not a mutation. Cannot undo first innings after second innings starts or undo a finalized match. See CRICKET_RULES.md for unsupported events. Result approval freezes scoring. No live streaming or batch upload yet.

## Device lease and offline batch
Same match prefix. Assigned scorer only: GET /scoring-device returns {lease: null or {sessionId,generation,matchRevision,currentDevice}}. POST /scoring-device takes expectedRevision, expectedGeneration (0 if no lease), optional handoverReason. Initial acquisition does not advance revision; explicit handover does. POST /events/batch accepts {deliveries:[RecordDelivery,...]} up to 100, returns acknowledged eventId/acceptedRevision pairs and current scorecard. Batch rejection is atomic. PUT /visibility takes {public:boolean,expectedRevision:number}, organization owner/admin only, defaults private. Public read endpoints are not enabled yet.

## Public live scores and private WebSocket
GET /api/v1/public/matches?status=LIVE|UPCOMING|RESULTS&limit=50&offset=0 lists opted-in matches without login. GET /api/v1/public/matches/{id}/scorecard returns scores and the approved result, or 404 for private matches. Use full=true for ball-by-ball breakdowns. Player labels default to anonymous; an owner/admin may explicitly enable public player display names for a match. PUT visibility remains owner/admin-only. WSS /ws/scores/{org}/{match} uses bearer header and membership authorization; initial and subsequent scorecard snapshots. No scoring commands on WebSocket. Public anonymous streaming is not enabled.

## Tournaments
Prefix /api/v1/organizations/{org}/tournaments. Bearer membership required, owner/admin manages competition, delegated team manager may register own team.
| Method | Path | Body |
|---|---|---|
| POST | / | name,season,competitionType,format,overs,teamSize,winPoints,tiePoints,groupCount |
| GET | / | limit,offset |
| GET | /{id} | none |
| GET/POST | /{id}/entries | POST teamId,squadId,seed,groupNumber |
| POST | /{id}/entries/{team}/review | approve |
| POST | /{id}/generate | none |
| GET | /{id}/fixtures | limit,offset |
| POST | /{id}/fixtures/{fixture}/schedule | venueId,scheduledStart,scheduledEnd |
| GET | /{id}/fixtures/{fixture}/attempts | none |
| GET | /{id}/standings | league/group league |
| POST | /{id}/advance | knockout only |
| POST | /{id}/finish | league/group league only |
See TOURNAMENT_MANAGEMENT.md for restrictions and tie handling.

## Statistics and search
Organization prefix /api/v1/organizations/{org}; membership required. GET /players/{id}/statistics and /teams/{id}/statistics optionally filter by format or tournament UUID. GET /players/{id}/match-history supports limit/offset. GET /leaderboards?metric=RUNS|WICKETS|FOURS|SIXES supports format,tournament,limit,offset. GET /search?q=... searches player and team names separately, with limit/offset for each list. Undefined ratios are null. Stats use completed approved matches, include all completed knockout replay attempts as career/tournament appearances, and exclude unfinished matches. Equal leaderboard metrics are not sporting tie-breaks.

## Awards and public tournaments
Authenticated org prefix: GET/POST /matches/{id}/awards and /tournaments/{id}/awards; POST {playerId,reason}. Owner/admin selects a participating player after finalization; one active award per subject. POST /awards/{id}/revoke {reason} retains history. GET includes revoked awards. PUT /tournaments/{id}/visibility {public:boolean} owner/admin. Anonymous GET /api/v1/public/tournaments and /api/v1/public/tournaments/{id}, limit/offset. Public fixtures expose team names and bracket positions; match-level details only when match itself is public. Tournament champion and status are intentionally public when tournament published. No player identities, award reasons or account data exposed.

GROUP_KNOCKOUT is an additional tournament competitionType with groupCount=2. POST /{id}/advance generates semifinals from unambiguous top-two group ranks, then advances winners. GET fixtures includes phase LEAGUE/KNOCKOUT; standings exclude playoff matches. POST finish is unavailable for knockout formats.

## Profile and media
GET/PUT /users/me/profile (displayName,bio,theme SYSTEM/LIGHT/DARK); POST /users/me/password (currentPassword,newPassword) revokes all sessions. GET/PUT/DELETE /users/me/photo and /organizations/{org}/photos/{type}/{id}, type PLAYER/TEAM/VENUE. PUT multipart part file, JPEG/PNG up to 5 MiB, dimensions capped, output JPEG up to 1024 px. Authenticated member reads; admin writes or linked player own photo. Account photo owner-only. Photos private, no public media route. Stored in PostgreSQL for transactional backups.

## Inbox, follows and audit
GET/PUT /users/me/notification-preferences (invitations,claims,matchResults booleans). GET /users/me/notifications?unreadOnly=false&limit=50&offset=0 returns notifications and unread count; POST /users/me/notifications/{id}/read or /notifications/read-all. GET /users/me/followed-matches; PUT/DELETE /users/me/followed-matches/{id}. Follow requires public match or membership, hidden matches excluded on reads. In-app notifications are generated transactionally for new invitations, claim decisions and approved followed-match results, not push notifications. GET /users/me/security-activity and /organizations/{org}/audit; latter admin/owner only, scoped resource events, paginated. Legacy ambiguous user-target audit events omitted.

Public scorecard innings also include additive aggregate counters `wides`, `noBalls`, `byes` and `legByes` from the current consistent scoring snapshot. These are runs, not delivery counts. The public view uses anonymous player labels unless the owner/admin explicitly enables public player names. Full breakdowns contain sanitized ball-by-ball summaries, without internal journal or player IDs. Match overs and innings legal balls support client-side run-rate and chase calculations. Private member scorecards retain per-player batting and bowling maps.

GET /api/v1/organizations/{org}/matches/{id}/report?recentLimit=60 (1–100; organization members only) returns matchId, revision, status and innings summaries. Each innings includes deliveryCount, recentDeliveries (oldest-first within the selected latest window), overs, fallOfWickets and partnerships. Effective deliveries exclude every reversed delivery; report reads match/revision and journal in a repeatable-read transaction. Over and ball fields are one-based slots; wides/no-balls repeat the slot until a legal delivery occurs. Partnership and over runs include extras. Wicket legalBalls uses the accepted state after dismissal. A report with more than 10,000 effective START/DELIVERY records returns 422 rather than truncating totals. No public match-report endpoint, account/session IDs or audit actor details are exposed.

Tournament detail adds `fixtureProgress` (private member view: mutually exclusive counts of generated current fixtures, including resolved, replayRequired, upcoming, inProgress, unscheduled, other and total) and `bracket` (all generated knockout fixtures, independent of fixture pagination). Anonymous tournament detail adds `fixtureCount` and `bracket` using the same sanitized fixture projection as the existing public list. Winner side is only available when a result is visible; independently private match IDs, schedules, outcomes and match status remain hidden. No future fixtures are synthesized by the API.

Inbox results include team names, winner, outcome and margin for accessible match results, invitation organization/status for the invitee and claim status for the claimant. Followed matches also include approved results. Both projections return public_match_id only for published matches. The account inbox is in-app only. No external push delivery is configured.

## Troubleshooting and match navigation
API and live handshake responses receive a server-generated X-Request-ID. The gc_request warning records HTTP errors and requests taking at least 2 seconds. Its fields are requestId, area, status and elapsedMs. This filter omits URLs, bodies, headers, IP addresses and user identifiers. Other framework logging remains independent.

GET /api/v1/organizations/{org}/audit supports optional resourceType (for example MATCH or TEAM), applied before pagination with the existing owner/admin checks. Notifications and followed matches include member_org_id for a visible private match. Use resource_id (notification) or id (followed match) to open the existing authenticated match endpoint. Only public matches have public_match_id.

## Public scorecard player names

Existing and new matches default to anonymous labels. Owners/admins may PUT `/api/v1/organizations/{org}/matches/{id}/visibility` with `{"public":true,"expectedRevision":39,"publicPlayerNames":true}` using the current match revision, after obtaining permission to publish the participating players' display names. The response includes `publicPlayerNames` in public match metadata. Player names and captaincy tags are consistent across innings, bowling, overs and partnerships. Duplicate names are disambiguated without exposing player IDs, roster IDs, contact details or account data. Send `publicPlayerNames:false` to return to anonymous labels, or `public:false` to remove the public match and clear the name setting. Previously downloaded copies may remain. Older visibility requests without the optional field preserve the setting while public.
