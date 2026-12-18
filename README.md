# Gully Cricket Pro — Backend
Independent cricket management platform using Kotlin, Spring Boot and PostgreSQL. Client: [gc-fe](https://github.com/YeragorlaChandrababu/gc-fe).

## Development
Java 21, Gradle 8.12.1, Docker Compose v2.
Copy .env.example to .env and set a strong unique DB_PASSWORD. Run docker compose up --build.
Health: http://localhost:8080/actuator/health
Local build: gradle clean check (Docker required for integration tests).
API routes use /api/v1. Native identity endpoints are implemented; all other non-health endpoints are denied by default. See docs/API.md and docs/AUTHENTICATION.md. For local email verification use docker compose -f compose.yaml -f compose.dev.yaml up --build and Mailpit at http://localhost:8025.
See ROADMAP.md and docs/ARCHITECTURE.md. Do not commit secrets or expose PostgreSQL publicly.
