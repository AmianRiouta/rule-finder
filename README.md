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
| 4 | Embeddings and hybrid search | done |
| 5 | Ask endpoint | done |
| 6 | Rule history: releases and their API | done |
| 7 | Admin web interface | done (no glossary: that feature does not exist yet) |

## Requirements

- Java 25 (Gradle downloads it through the toolchain if missing)
- Docker, for PostgreSQL, the jOOQ code generation and the integration tests
- Ollama with the embedding and chat models: `ollama pull bge-m3` and `ollama pull qwen3.5:4b`

## Quick start

```shell
cp .env.example .env          # then set a database password and API keys
docker compose up -d          # PostgreSQL + pgvector on 127.0.0.1:5432
./gradlew bootRun             # reads .env from the working directory
```

```shell
curl localhost:8080/actuator/health
curl -H "Authorization: Bearer $RULEFINDER_ADMIN_KEYS" -H 'Content-Type: application/json' \
     -d '{"slug":"example-game","name":"Example game","defaultLang":"english"}' \
     localhost:8080/api/v1/admin/rulesets
curl -H "Authorization: Bearer $RULEFINDER_READER_KEYS" localhost:8080/api/v1/rulesets
```

OpenAPI documentation is served at `/v3/api-docs` and `/swagger-ui.html` (a key is required). The admin
web interface is at `/admin` (see [Admin interface](#admin-interface)).

## Configuration

Settings come from environment variables (see `.env.example`) or any Spring Boot property source. At
startup, the application also reads `.env` from the working directory, with the lowest precedence: an
environment variable or any other property source wins over it. The tests never read it.

| Variable | Purpose |
|---|---|
| `RULEFINDER_DB_URL`, `RULEFINDER_DB_USER`, `RULEFINDER_DB_PASSWORD` | PostgreSQL connection |
| `RULEFINDER_READER_KEYS` | Comma-separated API keys with read access |
| `RULEFINDER_ADMIN_KEYS` | Comma-separated API keys with read and admin access |
| `RULEFINDER_MAX_UPLOAD_SIZE` | Maximum size of an uploaded file (default `50MB`) |
| `RULEFINDER_PROFILE_DIRS` | Comma-separated directories holding import profiles (default `data/profiles`) |
| `RULEFINDER_ADMIN_UI_USERNAME`, `RULEFINDER_ADMIN_UI_PASSWORD_HASH` | The admin interface's account: a username and a BCrypt hash of its password |
| `RULEFINDER_ADMIN_UI_SECURE_COOKIE` | `false` only for local development over plain HTTP (default `true`) |

### Security

Every endpoint except `/actuator/health` requires `Authorization: Bearer <key>`. Keys must be at least
32 characters long and unique; generate them with `openssl rand -base64 33`. They are compared in
constant time and never logged. `READER` keys can read; `ADMIN` keys can also manage rulesets and imports
(`/api/v1/admin/**`). Authentication (key → role) is separate from authorization (role → endpoints), so
OpenID Connect can replace API keys later.

Run the instance privately: neither PostgreSQL nor Ollama should be reachable from outside. The Compose
file binds them to `127.0.0.1`.

The admin interface has its own, separate security: see [Admin interface](#admin-interface). An API key
never opens it, and its session never opens the API.

## Importing rules

Imports follow a review workflow: **upload → PARSING → DRAFT → review the diff → publish or reject**.
The upload is checked at once (fields, profile, file parts, type, size, duplicate file) and answered with
**202 Accepted**, the import id and its `Location`; the files are then parsed in the background. Poll the
import until its `status` is `DRAFT`, or `FAILED` with a `failure`. A draft is written in one transaction
once the files are parsed, so a failed or bad import never touches published data. Only a parsed `DRAFT`
can be published; publication switches versions atomically, and previous versions are kept as
`SUPERSEDED`.

```shell
ADMIN="Authorization: Bearer $RULEFINDER_ADMIN_KEYS"
# Upload (the main file always goes in the part "file")
curl -H "$ADMIN" -F file=@data/rulebook.pdf -F profile=my-game -F title="Rulebook" -F version=2.1 \
     -F publishedOn=2026-06-01 localhost:8080/api/v1/admin/rulesets/example-game/imports
curl -H "$ADMIN" localhost:8080/api/v1/admin/imports/1        # status, progress, rule count, warnings, release
curl -H "$ADMIN" localhost:8080/api/v1/admin/imports/1/diff   # ADDED, CHANGED, REMOVED (text, attributes, page)
curl -H "$ADMIN" -X POST localhost:8080/api/v1/admin/imports/1/publish   # or .../reject
curl -H "$ADMIN" -X POST "localhost:8080/api/v1/admin/imports/1/publish?reviewedRelease=12"
```

- **Parsing** runs in the background, `rulefinder.ingestion.parallel-imports` at a time (default 2), with
  `progress` as a percentage. When `queue-capacity` imports are already waiting (default 10), an upload is
  refused with 503 and `Retry-After`.
- **Failures** give a `code` (`UNREADABLE_FILE`, `NO_RULES`, `INTERRUPTED`, `SERVER_BUSY`, `UNEXPECTED`)
  and a `reason` in English. An import still parsing when the server stops is marked `FAILED` with
  `INTERRUPTED` at the next start, instead of staying stuck: upload the file again. This assumes a single
  server per database.
- The same file cannot be imported twice into a ruleset (SHA-256), except after a failed attempt, which
  the new upload replaces.
- **Outdated reviews**: `reviewedRelease` (optional) is the latest release when the diff was reviewed. If
  the ruleset was published again since, the publication is refused with 409, and the diff, always
  computed against the current publication, must be reviewed again. Override changes do not count: they
  do not change the diff.
- Each import belongs to a **scope** (`core`, `appendix`, `expansion:one`…), given by the upload or the
  profile. A rule key is unique across the published scopes of a ruleset.
- Review warnings: duplicate keys (renamed `<key>-dup2`), rules without a source key, suspiciously short
  or long rules, unresolved references, joined rows matching no rule, text outside any rule, and text
  that seems to be in another language than the one it will be searched in (`LANGUAGE_MISMATCH`). The
  language check is local: it compares the share of stop words of each language in a sample of the text,
  using PostgreSQL's own dictionaries.
- **Overrides** correct a published rule without a new import:
  `PUT /api/v1/admin/rulesets/{slug}/overrides/{key}` with `{"body": "...", "reason": "..."}`, and
  `DELETE` to remove it. When a later import changes the corrected source text, the rule is reported
  with `overrideStale: true` until the override is written again. Writing the same override again
  changes nothing.
- Each publication and each override change creates a **release** (see [Rule history](#rule-history)).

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

**Search** is hybrid. It combines three rankings, merged with Reciprocal Rank Fusion; each hit says which
methods found it:

- `FULL_TEXT`: language-aware full-text search on titles and bodies (stemming in the language of each
  rule; quoted phrases, `or` and `-word` are supported);
- `TITLE`: trigram matching on titles, which tolerates typos;
- `VECTOR`: similarity of embedding vectors, which finds rules worded differently from the query.

When the embedding model is down or slower than `rulefinder.ai.embedding.query-timeout`, the search still
answers from the first two methods and the response says `"degraded": true`. Tune it under
`rulefinder.search` (`limit`, `candidates`, `title-similarity`, `vector-similarity`, `fusion-k`).

### Embeddings

Vectors are computed locally by Ollama and stored by hash of the effective text (override included) and
model name, so unchanged text is never embedded twice, even across rulesets. Publication embeds the missing
texts first, outside any database transaction, then switches versions in one short transaction. If Ollama
is down, the import is still published and a background task (`rulefinder.ai.embedding.backfill-interval`)
embeds what is missing later. Overrides are embedded when they are saved.

| Variable | Default | Purpose |
|---|---|---|
| `RULEFINDER_OLLAMA_URL` | `http://localhost:11434` | Ollama server; keep it private |
| `RULEFINDER_EMBEDDING_MODEL` | `bge-m3` | Embedding model |
| `RULEFINDER_EMBEDDING_DIMENSIONS` | `1024` | Vector size; must match the model and the database column |
| `RULEFINDER_EMBEDDING_NUM_GPU` | `0` | GPU layers; `0` runs the embedding model on the CPU and leaves the GPU to the chat model |
| `RULEFINDER_EMBEDDING_KEEP_ALIVE` | `-1m` | How long Ollama keeps the model loaded; negative keeps it loaded |
| `RULEFINDER_OLLAMA_CONNECT_TIMEOUT`, `RULEFINDER_OLLAMA_READ_TIMEOUT` | `5s`, `5m` | Ollama HTTP timeouts |

The application refuses to start when `RULEFINDER_EMBEDDING_DIMENSIONS` differs from the
`rule_embedding.embedding` column, or from what the model produces when it can be reached. A model with
another dimension needs a new Liquibase changeset for the column. Vectors of a previous model stay in the
table unused; the backfill computes those of the new one.

To keep both models loaded and avoid swapping, start Ollama with `OLLAMA_MAX_LOADED_MODELS=2` (the Compose
file does).

**Snapshots** give an offline client the whole ruleset:

```shell
curl -H "$READER" localhost:8080/api/v1/rulesets/example-game/snapshot/version   # {"version": "12"}
curl -H "$READER" --compressed -D - localhost:8080/api/v1/rulesets/example-game/snapshot
curl -H "$READER" -H 'If-None-Match: "f2-r12"' localhost:8080/api/v1/rulesets/example-game/snapshot  # 304
```

The snapshot is JSON sent with `Content-Encoding: gzip`. Its version is the latest release number
(`"0"` before the first publication), so it changes with every publication and override change, and only
then. The `ETag` combines the snapshot format and the release (`"f2-r12"`): a client holding a snapshot of
an older format downloads it again.

The snapshot holds no old texts. For each rule it gives `versionCount` (how many distinct versions the
rule has had), `lastChangedRelease` and `lastChangedAt`, so an app can show a "changed" badge offline and
load the [history](#rule-history) on demand.

Rule text is returned as plain text. Clients must display it as text, never interpret it as HTML.

## Rule history

Every change to the published content of a ruleset creates an immutable **release**, numbered 1, 2, 3…
per ruleset: publishing an import, and creating, editing or deleting an override. Releases store no rule
text: the content of any release is rebuilt from the imports and override revisions up to it. Search and
questions only ever use the latest release; drafts, failed and rejected imports never appear in a release.

```shell
curl -H "$READER" localhost:8080/api/v1/rulesets/example-game/releases                  # newest first
curl -H "$READER" localhost:8080/api/v1/rulesets/example-game/releases/12/changes       # ADDED, CHANGED, REMOVED
curl -H "$READER" --compressed localhost:8080/api/v1/rulesets/example-game/releases/12/snapshot
curl -H "$READER" localhost:8080/api/v1/rulesets/example-game/rules/core.2.1/history
curl -H "$READER" "localhost:8080/api/v1/rulesets/example-game/rules/core.2.1?release=12"
```

- **`releases`**: number, `cause` (`PUBLICATION`, `OVERRIDE_CREATED`, `OVERRIDE_UPDATED`,
  `OVERRIDE_DELETED`), the source document of a publication, or the rule key of an override change.
- **`changes`**: the rules a release added, changed or removed compared with the previous release, with
  their old and new effective text. A rule is changed when its title, effective text or attributes change.
- **`snapshot`** of a release: the same format as the current snapshot.
- **`history`**: the distinct versions of a rule, newest first, with the full text, first and last
  release, source title, version, page and whether the text came from an override. Consecutive releases
  that did not change the rule are merged, and the source shown is the one where that version began. It
  works for rules that no longer exist: `removedInRelease` says when a version ended by removal, and a
  rule removed then restored has a version for each period. `current` marks the version in effect.
- **`rules/{key}?release=N`**: the rule as it was in that release. Without `release`, the current rule.
  Every rule response gives the release it was read from.

Two dates are returned, and they often differ: `publishedOn` is the **official date of the source
document**, as given at import; `releasedAt` (and `firstReleasedAt`, `removedAt`, `lastChangedAt`) is
the **date the release was created on this server**.

Lists take `page` (from 0) and `size` (default 50, at most 200), and return `items`, `totalItems` and
`totalPages`. An unknown release is 404. A release never changes, so the responses for one release
(`changes`, its `snapshot`, a rule at a release) have an `ETag` and `Cache-Control: private,
max-age=31536000, immutable`; the release list and histories are revalidated with their `ETag`.

In the database, published history is append-only: triggers reject any update or deletion of releases,
override revisions, and published or superseded imports with their rules and documents.

**Releases before this feature.** When the schema is upgraded, existing publications (superseded ones
included) and current overrides become releases in chronological order, by publication date and by the
override's last update. Earlier texts of an override, and overrides deleted before the upgrade, were
never stored and cannot be recovered: releases before an override's last update show the source text.

## Admin interface

A web interface for administrators, at `/admin`, served by the same application (Thymeleaf and htmx, all
assets bundled: no Node build, no CDN). It uses the same services as the REST API, and every rule it
applies (publication checks, confirmations, the language lock) lives in those services.

**Pages.**

- **Rulesets**: list and create them, with their content language. The language can change until the
  ruleset has its first import, then never.
- **Import**: choose the import profile (its file fields follow), the scope, the document title, version
  and official date, then upload the files. The page shows the ruleset language; a document that seems to
  be in another language gets a warning in the review.
- **Import page**: parsing progress, polled every second, then the outcome: the failure with its reason, or
  the review of the draft. The review shows the parsing warnings first, then the added, changed and
  removed rules with their counts, filters by change and by key or title, the page of each rule, the
  attributes that changed, and a word-level diff of changed text.
- **Publish or reject**: a confirmation shows the rules affected and the release a publication creates.
  When a draft removes more than 20% of the rules published in its scope, the ruleset identifier must be
  typed to confirm. If the ruleset was published again since the review, the publication is refused and
  the review is shown again with the recomputed differences.
- **Imports**: the imports of each ruleset, newest first, with their status and release.
- **Releases**: the releases of each ruleset, newest first, with their number, date (on this server),
  cause and source document or rule; each release shows the rules it added, changed or removed, with a
  word-level diff of changed text.
- **Rule**: the current text, its source and attributes; create, edit or delete its override. A stale
  override is highlighted, with the new source text. Saving or deleting an override publishes at once.
  Below, the past versions of the rule, and the difference between any two of them. A removed rule keeps
  its page, which says when it was removed; open it from a release or by its key. History is read-only.

Messages from the services (validation details, parsing warnings) are shown in English under a translated
summary.

**Account.** There is one account, set by `RULEFINDER_ADMIN_UI_USERNAME` and
`RULEFINDER_ADMIN_UI_PASSWORD_HASH`. Only a BCrypt hash of the password is configured, never the password.
Without both, nobody can sign in. Generate the hash with `htpasswd` (Apache tools), which prompts for the
password so it stays out of the shell history:

```shell
htpasswd -nBC 12 "" | tr -d ':\r\n'
# or, without Apache tools installed:
docker run --rm -it httpd:2.4-alpine htpasswd -nBC 12 "" | tr -d ':\r\n'
```

The hash contains `$` characters: in `.env`, put it between single quotes.

**Security.**

- The admin pages have their own filter chain: form login with a session for the `ADMIN` role, separate
  from the stateless REST API. An API key never opens `/admin`, and an admin session never opens the API.
- The session cookie is `HttpOnly`, `SameSite=Strict`, limited to `/admin`, and `Secure` unless
  `RULEFINDER_ADMIN_UI_SECURE_COOKIE=false` (local development over plain HTTP only). Sessions end after
  30 minutes without activity.
- Every form and every htmx request carries a CSRF token.
- Sign-in is limited: after 5 failures within 15 minutes from one address, or for one username, sign-in
  is refused until older failures expire (`rulefinder.admin-ui.max-login-failures`, `login-lockout`).
  Failures are counted in memory. Behind a reverse proxy, let the application see client addresses
  (`server.forward-headers-strategy=native`), or all clients share one count.
- Only the health check, the sign-in page and its assets are public.
- The pages allow scripts and styles from the application only (`Content-Security-Policy`). Imported
  text is always escaped, never rendered as HTML.

**Languages.** The interface is in English (default) and French. It follows the browser's language; the
language switch stores a choice in a cookie. Dates and numbers follow the selected language, and times
are shown in UTC (they are also stored and returned by the API in UTC). The interface language never
changes rule content: rule text is marked with the language of its ruleset.

## Asking questions

```shell
curl -H "$READER" -H 'Content-Type: application/json' \
     -d '{"question": "How many points is golden fruit worth?", "scope": "core"}' \
     localhost:8080/api/v1/rulesets/example-game/ask
```

The answer comes from a fixed pipeline, not an agent:

1. The hybrid search retrieves the best rules, and the rules they reference (one level) are added, up to
   `rulefinder.ask.max-rules` (5).
2. The local chat model is asked to answer only from those rules, in the language of the question, and to
   reply with flat JSON listing the keys of the rules it used.
3. The reply is validated in code, and every cited key must be one of the rules supplied. An invalid reply
   is retried once.
4. Otherwise the status is `NOT_FOUND`, with a `reason` (`NO_RULES`, `NO_EVIDENCE`, `INVALID_OUTPUT`,
   `INVALID_CITATIONS`). The model's general knowledge is never used instead.
5. The citations carry the exact text, title, page, document version and date **from the database**, never
   text written by the model. The metadata gives the model name, latency, token usage, the rules supplied
   and the rules left out.

Imported documents are untrusted: the instructions tell the model that rules are data, angle brackets in
imported text are replaced so that a document cannot close its `<rule>` tag or open a new one, and citations
outside the supplied rules are refused. Questions are limited in length (500 characters) and rate (`RULEFINDER_ASK_REQUESTS_PER_MINUTE`
per API key, 10 by default; `429` with `Retry-After` beyond). The model answers one question at a time;
a question waiting longer than `rulefinder.ask.queue-timeout` (2 minutes), or asked while Ollama is
unavailable, gets `503`.

### The chat model

The prompt is designed for a small model on modest hardware (32 GB RAM, 4 GB VRAM): short static
instructions first, so that Ollama can reuse the prompt prefix, then the rules, then the question. Few
rules and short answers. The context window is set explicitly; when the rules do not fit, the
lowest-ranked ones are left out whole and this is logged; a rule is never truncated.

| Variable | Default | Purpose |
|---|---|---|
| `RULEFINDER_CHAT_MODEL` | `qwen3.5:4b` | Chat model |
| `RULEFINDER_CHAT_CONTEXT_SIZE` | `8192` | Context window, in tokens |
| `RULEFINDER_CHAT_MAX_ANSWER_TOKENS` | `512` | Longest answer, reserved in the window |
| `RULEFINDER_CHAT_KEEP_ALIVE` | `-1m` | How long Ollama keeps the model loaded; negative keeps it |
| `RULEFINDER_CHAT_THINK` | `false` | Reasoning before answering; keep it off for small models |
| `RULEFINDER_ASK_MAX_RULES` | `5` | Rules given to the model, references included |

**Changing the chat model** needs only `RULEFINDER_CHAT_MODEL` (and, if its window differs,
`RULEFINDER_CHAT_CONTEXT_SIZE`) and a restart: no code change, no data migration, no re-embedding, since
embeddings use their own model. Pull it first with `ollama pull <model>`. Leave `RULEFINDER_CHAT_THINK`
off: with thinking on, small models can spend the whole answer budget reasoning and return nothing.

## Database

The schema is managed by Liquibase (`src/main/resources/db/changelog`) and is the single source of truth.
Changes go into a new formatted SQL file in `changes/`, named `<UTC yyyyMMddHHmmss>__<name>.sql`; every
changeset has a rollback, and an applied changeset is never edited.

Data access uses jOOQ. The classes are generated from the migrated schema by `./gradlew generateJooq`,
which starts a temporary pgvector container, applies the changelog and runs the Kotlin generator into
`build/generated-sources/jooq`. The build runs it automatically, and only when the changelog or the
generator changes.


## Development

```shell
./gradlew build          # ktlint, unit tests, Testcontainers integration tests
./gradlew ktlintFormat   # fix formatting
```

The build never needs a running Ollama server. Test fixtures use a small fictional game.

## Licence

[Apache License 2.0](LICENSE)
