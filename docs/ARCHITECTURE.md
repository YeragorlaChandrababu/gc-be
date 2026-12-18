# Architecture
Modular monolith, feature packages for identity, authorization, organizations, players, teams, venues, matches, scoring, competitions, sync, statistics, public APIs and platform operations. Modules own their data writes; use explicit service contracts rather than reaching across repositories.
PostgreSQL is authoritative; Flyway owns schema; Hibernate validates rather than alters it. UUIDs and UTC timestamps are standard. Match events are immutable; corrections append events. Transactional outbox publication follows committed changes.
Android uses Room to persist pending client-generated event IDs and reconciles only acknowledged events. Conflicting revisions must never silently overwrite histories.
API version prefix /api/v1. Default deny until native authentication, session revocation and resource-scoped authorization are implemented. Production deployment requires HTTPS, secret management, rate limits, monitored backups and tested recovery.
