# Gully Cricket Pro — Backend

Independent cricket management platform. Kotlin, Spring Boot, PostgreSQL, Flyway, REST and WebSockets. Firebase is optional for legacy identity migration, not a runtime dependency.

Client repository: [gc-fe](https://github.com/YeragorlaChandrababu/gc-fe). Legacy `fe-gc` is not modified.

## Delivery plan
1. Project foundation, PostgreSQL, migrations, Docker and CI.
2. Native identity, accounts, sessions and scoped authorization.
3. Organizations, players, claims, teams, squads and venues.
4. Match lifecycle and immutable scoring events.
5. Offline synchronization and live scores.
6. Tournaments, fixtures and standings.
7. Statistics, public APIs, media, notifications and administration.
8. Security, deployment, backups and migration.

Never commit credentials or production data. All API contracts use `/api/v1/`.
