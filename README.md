# rolecall

`rolecall` is a standalone backend service that ingests job postings from
thousands of company career boards (Greenhouse, Lever, Ashby), normalizes and
deduplicates them into a Postgres store, and exposes a private, versioned HTTP
search API. It knows nothing about users, profiles, or application state — it
is a pure job search engine that other apps (e.g. a "Discover" view in a job
tracker) call server-to-server to show applicants postings across the whole
market, jobright.ai-style, without every consumer having to run its own
scraping pipeline. It's also a portfolio piece: a production-shaped Java 21 /
Spring Boot 3 data-ingestion service demonstrating virtual-thread concurrency,
a real ETL pipeline with polite high-volume fetching, Postgres full-text
search, and containerized integration tests.

## Architecture

```
┌──────────────────────────────────────────────────────────────┐
│ rolecall (Spring Boot)                                         │
│                                                                │
│  Scheduler ── @Scheduled ──▶ IngestionService                  │
│                               ├─ selects due boards (staggered)│
│                               ├─ virtual-thread worker pool    │
│                               │    per-host semaphore + rate   │
│                               │    limiter + conditional GET   │
│                               ├─ ProviderAdapter (GH/Lever/Ashby)│
│                               │    → NormalizedPosting          │
│                               └─ JobUpsertService (dedupe,      │
│                                    last_seen, expire, FTS vector)│
│                                                                │
│  REST: JobSearchController  GET /v1/jobs, admin; Actuator      │
│         └─ JobSearchService (hybrid FTS + filters, ranking)    │
│                                                                │
│  Persistence: Spring Data JPA + Postgres (Flyway migrations)   │
└──────────────────────────────────────────────────────────────┘
```

Package layout (`com.rolecall`):
- `ingest/` — scheduler, ingestion service, worker pool, rate limiter, HTTP client wrapper
- `provider/` — `ProviderAdapter` + `GreenhouseAdapter`, `LeverAdapter`, `AshbyAdapter`
- `job/` — job search controller/service, upsert service, DTOs
- `pool/` — board pool entity/repository, seeding, admin endpoints
- `config/` — Spring config, API-key interceptor, properties, ingestion health indicator

## Quickstart

Requires Docker Desktop.

```bash
docker compose up --build
```

This builds the app image, starts Postgres, waits for its healthcheck, runs
Flyway migrations, seeds the ~38 starter boards (`ROLECALL_SEED_ENABLED=true`
by default in Compose), and starts the API on `http://localhost:8080`.

Check health:

```bash
curl -s http://localhost:8080/actuator/health
```

Trigger a sweep and query jobs (default dev API key is `dev-key-change-me`,
override with `ROLECALL_API_KEY`):

```bash
curl -s -X POST -H "X-Api-Key: dev-key-change-me" http://localhost:8080/v1/admin/ingest

curl -s -H "X-Api-Key: dev-key-change-me" \
  "http://localhost:8080/v1/jobs?include=react,typescript&exclude=senior,staff&location=remote&since=30d&pageSize=5"
```

## API reference

All routes below (except `/actuator/**`) require an `X-Api-Key` header
matching the configured `rolecall.api-key` (env `ROLECALL_API_KEY`), checked
with a constant-time comparison. This service is meant to be called
server-to-server only — the key should never reach a browser.

### `GET /v1/jobs`

Query params:

| Param | Type | Default | Meaning |
|---|---|---|---|
| `include` | comma-separated | (none = match all) | keywords matched against the full-text search vector (title/department/team/description); ranked into `score` |
| `exclude` | comma-separated | (none) | postings excluded when a term appears in the **title** |
| `location` | comma-separated | (none) | at least one term must appear in the job's `location` |
| `since` | `Nd` (e.g. `7d`, `30d`) or ISO date | (none) | filters by `posted_at` (falls back to `first_seen_at` if a board omits a date) |
| `sort` | `relevance` \| `newest` | `relevance` | result ordering; an unknown value is a `400` |
| `openOnly` | boolean | `true` | excludes postings whose `closed_at` is set |
| `page` | int | `1` | 1-based page number |
| `pageSize` | int | `25` | capped at `50` |

Ranking: each `include` term runs through Postgres
`websearch_to_tsquery('english', term)` (handles multi-word phrases like
`"full stack"`), OR'd together, matched against a generated `search_vector`
column and ranked with `ts_rank`. The English stemmer means `engineering`,
`engineers`, and `engineer` all match each other.
`exclude`/`location`/`since`/`openOnly` are applied as plain SQL filters on top.

Ordering is chosen by `sort`:

- `relevance` (default) — `score` desc, then recency, then `id`.
- `newest` — recency desc, then `score`, then `id`.

Both order recency on `coalesce(posted_at, first_seen_at)`, because a large
share of boards omit a posting date and sorting on `posted_at` alone would
bury every undated job. The clause itself comes from the `SortOrder` enum, so
no caller input ever reaches the `ORDER BY`.

Example:

```bash
curl -s -H "X-Api-Key: dev-key-change-me" \
  "http://localhost:8080/v1/jobs?include=react,typescript&exclude=senior,staff&location=remote&since=30d&pageSize=5"
```

Example response:

```json
{
  "jobs": [
    {
      "id": 431,
      "company": "Acme",
      "provider": "greenhouse",
      "title": "Frontend Engineer",
      "location": "Remote - US",
      "url": "https://boards.greenhouse.io/acme/jobs/12345",
      "postedAt": "2026-07-18T00:00:00Z",
      "score": 0.83,
      "matched": ["react", "typescript"]
    }
  ],
  "page": 1,
  "pageSize": 5,
  "total": 214,
  "hasMore": true
}
```

`matched` lists which `include` terms actually hit, for building filter chips
in a UI. Full job `description` is intentionally not returned by the list
endpoint (kept lean at scale); only summary fields are.

### Admin endpoints (`/v1/admin`)

- `POST /v1/admin/boards` — add or reactivate a board.
  Body: `{"provider": "GREENHOUSE" | "LEVER" | "ASHBY", "token": "acme", "companyName": "Acme"}`.
  Idempotent by `(provider, token)`: `201` for a new board, `200` if it
  already existed (also resurrects a `DEAD` board back to `OK`).
- `DELETE /v1/admin/boards/{id}` — deactivate a board (removed from the fetch
  rotation; rows are not deleted).
- `POST /v1/admin/ingest` — trigger an ingestion sweep immediately (runs
  asynchronously; returns `202 {"status": "started"}`). This is also how the
  scheduled sweep is exercised on demand for dev/testing.

### Health & metrics

- `GET /actuator/health` — liveness/readiness, including a DB check and a
  custom `ingestion` health component (`activeBoards`, `openJobs`,
  `lastSuccessfulSweep`).
- `GET /actuator/metrics` — standard Spring Boot metrics.

Both are open (no API key) since they're meant for infra/orchestration
probes, not the data API.

## How ingestion works

A sweep every 6 hours (`rolecall.ingest.cron`, default `0 0 2/6 * * *` UTC —
02:00/08:00/14:00/20:00) — or an on-demand `POST /v1/admin/ingest` — walks
every `active`, non-`DEAD` board in `board_pool`. Overlap is impossible: a
sweep already in progress makes the next trigger a logged no-op, so a run that
outlasts its window never stacks.

Each sweep:

1. **Concurrency & politeness** — boards are fetched on a virtual-thread
   worker pool, gated per host by a **semaphore** (max in-flight requests,
   `rolecall.ingest.per-host-concurrency`) and a **token-bucket rate limiter**
   (`rolecall.ingest.requests-per-second`), so no single provider host (e.g.
   `boards.greenhouse.io`) is hammered regardless of pool size.
2. **Conditional requests** — each fetch sends `If-None-Match` /
   `If-Modified-Since` from the board's stored `etag`/`last-modified`. A `304`,
   or a response body whose hash matches the stored `content_hash`, short-circuits
   straight to "skip": only `last_fetched_at` is bumped, no parse/upsert work
   happens, and `last_parsed_at` is deliberately left untouched.
3. **Normalize** — the matching `ProviderAdapter` (Greenhouse/Lever/Ashby)
   maps raw JSON into a `NormalizedPosting`; entries missing a required field
   are dropped.
4. **Upsert** — each posting is upserted by dedupe key
   `(provider, company_token, external_id)`; `last_seen_at` is bumped and
   `closed_at` is cleared if the job had previously disappeared and reappeared.
   The board's `last_parsed_at` is then set to now.
5. **Expiry (parse-scoped)** — expiry only runs against boards that were
   actually **parsed** in this sweep (a fresh 200, not a conditional/hash
   skip): any of that board's jobs with `last_seen_at < last_parsed_at` get
   `closed_at = now`, since they left the board. Boards that were skipped as
   unchanged are never expired against — their jobs are still live even
   though nothing was re-parsed this run. This is the reason `last_parsed_at`
   is tracked separately from `last_fetched_at`: expiring against skipped
   boards would mass-close every unchanged board's open jobs.
6. **Backoff & pruning** — on `429`/`5xx`, the fetcher backs off
   exponentially with jitter and honors `Retry-After`. Hard failures increment
   `consecutive_failures`; once a board crosses
   `rolecall.ingest.failure-threshold` it is marked `DEAD` and dropped from
   the rotation (it can be resurrected via `POST /v1/admin/boards`).
7. **Isolation** — each board is fetched/parsed in its own try/catch; one
   board's failure never aborts the sweep.

## Expanding the seed list

The v1 starter list (`src/main/resources/seed-boards.csv`, ~38 companies
across Greenhouse/Lever/Ashby) is loaded on startup when
`ROLECALL_SEED_ENABLED=true` (the Compose default). It proves the pipeline
end-to-end but is intentionally small — growing toward the target 2–3k+
board pool is a manual, license-checked curation step, not something this
repo vendors automatically:

1. Source a community token directory — e.g. the company-token lists
   maintained by existing open-source job-board aggregators such as
   [job-board-aggregator](https://github.com/) or OpenPostings-style
   projects (search GitHub for "greenhouse lever ashby company tokens").
2. **Check that source list's license before importing anything from it**,
   and add an attribution line to this README's Acknowledgements section
   naming the source and its license once you've picked one — this repo does
   not ship a pre-vendored 2-3k list precisely to keep that check a deliberate,
   human step rather than an implicit one.
3. Append rows to `seed-boards.csv` in the same `provider,token,company_name`
   format and restart the app with `ROLECALL_SEED_ENABLED=true` (seeding is
   idempotent — upsert by `(provider, token)`, safe to re-run), **or** skip
   the file entirely and `POST` boards one at a time (or scripted in a loop)
   to `POST /v1/admin/boards`.

### Acknowledgements

_No external token list has been imported yet beyond the hand-picked v1
starter set in `seed-boards.csv`. When you import a community list per the
steps above, add its name, URL, and license here._

## Tests

```bash
./mvnw test
```

Integration tests use Testcontainers to spin up a real Postgres 16 container
per test class — **Docker must be running** to execute the suite (the same
Docker Desktop instance used for `docker compose up`). 38 tests cover schema
migrations, provider adapters, the ingestion service (fetch/upsert/expire
semantics including the parse-scoped expiry rule), the search service/ranking,
the board seeder, and API security (auth + admin + actuator).

## Tech stack

- **Java 21** — virtual threads for concurrent board fetching.
- **Spring Boot 3** — Spring Web (REST API), Spring Data JPA (Postgres),
  `@Scheduled` (6-hourly ingestion trigger), Actuator (health/metrics).
- **Postgres 16** — job store + generated `tsvector` full-text search column.
- **Flyway** — versioned schema migrations.
- **JDK `HttpClient`** — HTTP fetches, run on a virtual-thread executor.
- **Jackson** — JSON parsing.
- **Hand-rolled token bucket + semaphore** — per-host rate limiting and
  concurrency caps.
- **JUnit 5 + Testcontainers (Postgres)** — real integration tests, no mocks
  for the database.
- **Maven** — build. **Docker / Docker Compose** — local runtime and CI.

## Security & before deploying

This is a local-first v1. Before deploying anywhere reachable beyond your
own machine, change the following:

- **Change default credentials.** `docker-compose.yml` ships dev defaults
  for local use only: the Postgres user/password (`rolecall`/`rolecall`)
  and `ROLECALL_API_KEY` (falls back to `dev-key-change-me`). Set a strong
  `ROLECALL_API_KEY` and real DB credentials via environment before
  deploying anywhere reachable. The app fails fast if `rolecall.api-key`
  is blank.
- **Actuator exposure.** `/actuator/health` is intentionally unauthenticated
  (liveness/readiness) and currently shows operational details (active
  board count, open job count, last sweep time, DB status) because
  `management.endpoint.health.show-details: always`. These are
  low-sensitivity operational metrics, but for a public deployment
  restrict them — e.g. run actuator on a separate internal management
  port (`management.server.port`), or set `show-details: never` for the
  public probe.
- **The `/v1/**` API** requires the `X-Api-Key` header (constant-time
  checked) and should always be served over TLS in deployment so the key
  isn't sent in cleartext.
- **Optional IP allowlist for admin.** Set `rolecall.admin-allowed-cidrs`
  (env `ROLECALL_ADMIN_ALLOWED_CIDRS`) to a comma-separated list of IPs or
  CIDR blocks to restrict `/v1/admin/**` to your own address on top of the
  key — e.g. `ROLECALL_ADMIN_ALLOWED_CIDRS=203.0.113.7,198.51.100.0/24`.
  Empty (the default) means key-only. The check runs *after* the key check,
  so it can only narrow access, never widen it.

  `/v1/jobs` is deliberately **not** covered. Its callers are server-side
  functions in a consumer app (for the tracker, a Convex action), whose
  egress addresses are neither stable nor published; an allowlist there
  would break the client without warning the moment the platform moved
  hosts. Keep that endpoint guarded by the key + TLS, and rotate the key if
  it leaks.

  Behind a reverse proxy the client address is read from the **rightmost**
  `X-Forwarded-For` entry. A proxy appends the address it received the
  connection from, so with one trusted hop the last entry is the only one it
  wrote; everything left of it came from the caller and is forgeable. The
  Caddyfile also pins the header to `{remote_host}`, discarding client-supplied
  values before they reach the app. Both are needed — the parsing keeps the
  check sound if the proxy config changes, and the proxy config keeps it sound
  if another hop is added.

  This assumes exactly one trusted proxy. Putting a CDN or load balancer in
  front shifts which entry is trustworthy, and `AdminIpAllowlistInterceptor`
  must be revisited alongside it.
