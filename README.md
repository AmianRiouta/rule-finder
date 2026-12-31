# rule-finder

A self-hosted backend that imports rulebooks for any game, sport or regulation, keeps their versions,
and lets clients search them or ask questions in natural language with cited answers. All AI models run
locally through Ollama: questions and rule text never leave your machine. The main client is an
offline-first mobile app, built separately.

> **Content notice.** This repository contains code only. You are responsible for having the right to
> use, store and process any content you import. Never commit imported files or data to a public
> repository: the `data/` directory is git-ignored for that purpose.

## Status

Work proceeds in milestones:

| Milestone | Scope | Status |
|---|---|---|
| 1 | Project skeleton, database schema, security, CI | done |
| 2 | Ingestion, diff, publication, overrides | planned |
| 3 | Full-text and trigram search, snapshot | planned |
| 4 | Embeddings and hybrid search | planned |
| 5 | Ask endpoint | planned |

## Requirements

- Java 25 (Gradle downloads it through the toolchain if missing)
- Docker, for PostgreSQL, the jOOQ code generation and the integration tests
- Ollama with the chat and embedding models (from milestone 4)

## Quick start

```shell
cp .env.example .env          # then set a database password and API keys
docker compose up -d          # PostgreSQL + pgvector on 127.0.0.1:5432
set -a; . ./.env; set +a
./gradlew bootRun
```

```shell
curl localhost:8080/actuator/health
curl -H "Authorization: Bearer $RULEFINDER_ADMIN_KEYS" -H 'Content-Type: application/json' \
     -d '{"slug":"example-game","name":"Example game","defaultLang":"english"}' \
     localhost:8080/api/v1/admin/rulesets
curl -H "Authorization: Bearer $RULEFINDER_READER_KEYS" localhost:8080/api/v1/rulesets
```

OpenAPI documentation is served at `/v3/api-docs` and `/swagger-ui.html` (a key is required).

## Configuration

Settings come from environment variables (see `.env.example`) or any Spring Boot property source.

| Variable | Purpose |
|---|---|
| `RULEFINDER_DB_URL`, `RULEFINDER_DB_USER`, `RULEFINDER_DB_PASSWORD` | PostgreSQL connection |
| `RULEFINDER_READER_KEYS` | Comma-separated API keys with read access |
| `RULEFINDER_ADMIN_KEYS` | Comma-separated API keys with read and admin access |
| `RULEFINDER_MAX_UPLOAD_SIZE` | Maximum size of an uploaded file (default `50MB`) |

### Security

Every endpoint except `/actuator/health` requires `Authorization: Bearer <key>`. Keys must be at least
32 characters long and unique; generate them with `openssl rand -base64 33`. They are compared in
constant time and never logged. `READER` keys can read; `ADMIN` keys can also manage rulesets and imports
(`/api/v1/admin/**`). Authentication (key → role) is separate from authorization (role → endpoints), so
OpenID Connect can replace API keys later.

Run the instance privately: neither PostgreSQL nor Ollama should be reachable from outside. The Compose
file binds them to `127.0.0.1`.

## Database

The schema is managed by Liquibase (`src/main/resources/db/changelog`) and is the single source of truth.
Changes go into a new formatted SQL file in `changes/`, named `<UTC yyyyMMddHHmmss>__<name>.sql`; every
changeset has a rollback, and an applied changeset is never edited.

Data access uses jOOQ. The classes are generated from the migrated schema by `./gradlew generateJooq`,
which starts a temporary pgvector container, applies the changelog and runs the Kotlin generator into
`build/generated-sources/jooq`. The build runs it automatically, and only when the changelog or the
generator changes.

The `rule_embedding.embedding` column has a fixed dimension (1024). Using an embedding model with another
dimension requires a new changeset.

## Development

```shell
./gradlew build          # ktlint, unit tests, Testcontainers integration tests
./gradlew ktlintFormat   # fix formatting
```

The build never needs a running Ollama server. Test fixtures use a small fictional game.

## Licence

[Apache License 2.0](LICENSE)
