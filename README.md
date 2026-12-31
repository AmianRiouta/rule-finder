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
| 2 | Ingestion, diff, publication, overrides | done |
| 3 | Full-text and trigram search, snapshot | done |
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
| `RULEFINDER_PROFILE_DIRS` | Comma-separated directories holding import profiles (default `data/profiles`) |

### Security

Every endpoint except `/actuator/health` requires `Authorization: Bearer <key>`. Keys must be at least
32 characters long and unique; generate them with `openssl rand -base64 33`. They are compared in
constant time and never logged. `READER` keys can read; `ADMIN` keys can also manage rulesets and imports
(`/api/v1/admin/**`). Authentication (key → role) is separate from authorization (role → endpoints), so
OpenID Connect can replace API keys later.

Run the instance privately: neither PostgreSQL nor Ollama should be reachable from outside. The Compose
file binds them to `127.0.0.1`.

## Importing rules

Imports follow a review workflow: **upload → DRAFT → review the diff → publish or reject**. A draft is
written in one transaction after the file has been parsed, so a failed or bad import never touches
published data. Publication switches versions atomically; previous versions are kept as `SUPERSEDED`.

```shell
ADMIN="Authorization: Bearer $RULEFINDER_ADMIN_KEYS"
# Upload (the main file always goes in the part "file")
curl -H "$ADMIN" -F file=@data/rulebook.pdf -F profile=my-game -F title="Rulebook" -F version=2.1 \
     -F publishedOn=2026-06-01 localhost:8080/api/v1/admin/rulesets/example-game/imports
curl -H "$ADMIN" localhost:8080/api/v1/admin/imports/1        # status, rule count, review warnings
curl -H "$ADMIN" localhost:8080/api/v1/admin/imports/1/diff   # ADDED, CHANGED, REMOVED (text and attributes)
curl -H "$ADMIN" -X POST localhost:8080/api/v1/admin/imports/1/publish   # or .../reject
```

- The same file cannot be imported twice into a ruleset (SHA-256).
- Each import belongs to a **scope** (`core`, `appendix`, `expansion:one`…), given by the upload or the
  profile. A rule key is unique across the published scopes of a ruleset.
- Review warnings: duplicate keys (renamed `<key>-dup2`), rules without a source key, suspiciously short
  or long rules, unresolved references, joined rows matching no rule, text outside any rule.
- **Overrides** correct a published rule without a new import:
  `PUT /api/v1/admin/rulesets/{slug}/overrides/{key}` with `{"body": "...", "reason": "..."}`, and
  `DELETE` to remove it. When a later import changes the corrected source text, the rule is reported
  with `overrideStale: true` until the override is written again.

### Import profiles

A profile is a YAML file `<name>.yml` in one of the profile directories. It holds everything specific to
a document: heading patterns, column mapping, reference patterns and key strategy. Keep real profiles in
the git-ignored `data/profiles/`. Two complete examples for a fictional game are in
[`examples/profiles/`](examples/profiles).

```yaml
# Both format sections are shown; a profile only needs the one matching its format.
format: pdf                 # or csv
scope: core                 # default scope of the imports
lang: english               # text search configuration; defaults to the ruleset language
key:
  strategy: number          # number (PDF heading number), column (CSV key column) or title (slug)
  prefix: "core."
references:
  patterns: ["(?i)see (?<key>\\d+(?:\\.\\d+)+)"]   # named group "key"
  column: related           # CSV only: a column listing referenced keys
  separator: "|"
checks: { minLength: 20, maxLength: 10000 }
pdf:
  columns: 0                # 0 = detect columns on each page
  headings:                 # whole-line patterns with a "title" group and optionally "number"
    - { pattern: "^(?<number>\\d+)\\.\\s+(?<title>.+)$", role: section }
    - { pattern: "^(?<number>\\d+\\.\\d+)\\s+(?<title>.+)$", role: rule }
  headerFooter: { zoneLines: 2, minPageRatio: 0.5 }
  ignoreLines: []
csv:
  delimiter: ";"
  encoding: UTF-8
  html: true                # strip HTML from all values (scripts and styles are dropped)
  columns: { key: id, title: name, body: text, section: kind, page: page }
  attributes: { cost: cost }          # attribute name -> column
  joins:                    # other uploaded files, matched on the key column
    - { part: effects, on: card_id, attribute: effects, columns: [timing, effect], appendToBody: "{timing}: {effect}" }
```

PDF rules are split at headings, never by length, and keep the page of their heading. Multi-column pages
are read column by column, and running headers and footers (lines repeated at the top or bottom of most
pages, digits ignored) are removed. Profiles are read on every import, so edits apply without a restart.

## Reading rules

All reading endpoints need a `READER` (or `ADMIN`) key and only ever return **published** rules with
their **effective text**: the override when there is one.

```shell
READER="Authorization: Bearer $RULEFINDER_READER_KEYS"
curl -H "$READER" localhost:8080/api/v1/rulesets/example-game/rules/core.2.1
curl -G -H "$READER" --data-urlencode "q=harvest fruit" --data-urlencode scope=core \
     localhost:8080/api/v1/rulesets/example-game/search
```

**Search** combines language-aware full-text search on titles and bodies (stemming in the language of
each rule; quoted phrases, `or` and `-word` are supported) with trigram matching on titles, which tolerates
typos. Both rankings are merged with Reciprocal Rank Fusion; each hit says which method found it. Tune it
under `rulefinder.search` (`limit`, `candidates`, `title-similarity`, `fusion-k`).

**Snapshots** give an offline client the whole ruleset:

```shell
curl -H "$READER" localhost:8080/api/v1/rulesets/example-game/snapshot/version   # {"version": "..."}
curl -H "$READER" --compressed -D - localhost:8080/api/v1/rulesets/example-game/snapshot
curl -H "$READER" -H 'If-None-Match: "<version>"' localhost:8080/api/v1/rulesets/example-game/snapshot  # 304
```

The snapshot is JSON sent with `Content-Encoding: gzip`, and its `ETag` is the version. The version
changes whenever a publication or an override changes the content; drafts and rejected imports do not
change it.

Rule text is returned as plain text. Clients must display it as text, never interpret it as HTML.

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
