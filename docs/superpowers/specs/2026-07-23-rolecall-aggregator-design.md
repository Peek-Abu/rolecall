# rolecall — Job Board Aggregator — Design

**Date:** 2026-07-23
**Status:** Approved (design); pending spec review
**Repo:** standalone (`C:\Users\bruka\Documents\Projects\rolecall`), separate from job-tracker

## Purpose

`rolecall` is a standalone backend service that ingests job postings from
thousands of company career boards (Greenhouse, Lever, Ashby), normalizes and
deduplicates them into a Postgres store, and exposes a private HTTP search API.
The `job-tracker` app's "Discover" view calls this API to show a user
apply-able jobs across the whole market — a self-hostable jobright.ai-style
feed — while `rolecall` itself stays stateless about users.

It is also a portfolio piece: a production-shaped Java/Spring Boot data
ingestion service demonstrating concurrency (virtual threads), a real ETL
pipeline, Postgres full-text search, polite high-volume fetching, and
containerized integration tests.

### Relationship to job-tracker

Two separate projects communicating over one HTTP contract:

```
rolecall (this repo)                         job-tracker (existing)
  ingest 1000s of boards      GET /jobs?…      Discover view
  normalize + dedupe      ◀──  (API key)  ───  global profile → API call
  store + expire          ───   jobs JSON  ──▶ reuse triage/applied flow
  serve search API
```

`rolecall` knows nothing about users, profiles, or triage state — it is a pure
job search engine. The tracker owns all user state. This spec covers ONLY
`rolecall`. The tracker's Discover view is a separate spec/plan (Project B).

## Decisions (locked)

| Question | Decision |
|---|---|
| Language/framework | Java 21 (LTS) + Spring Boot 3 |
| Build tool | Maven |
| Runtime (v1) | Local-first via Docker Compose (Spring app + Postgres) |
| Providers | Greenhouse, Lever, Ashby (all three) |
| Pool source | Seed from public OSS company-token lists; validate + prune on ingest; manual add/remove |
| Search | **Hybrid**: Postgres full-text relevance (ranked) for include matching + explicit exclude/location filters on top |
| v1 scale | ~2–3k boards, designed to scale to 20k+ |
| Proxies | Not in v1 (politeness over evasion); future "only if blocked" option |

## Tech stack

- **Java 21** — virtual threads for concurrent board fetching.
- **Spring Boot 3** — Spring Web (REST API), Spring Data JPA (Postgres),
  Spring's `@Scheduled` (ingestion trigger).
- **Postgres 16** — job store + `tsvector` full-text search.
- **Flyway** — versioned schema migrations.
- **JDK `HttpClient`** — HTTP fetches, run on a virtual-thread executor.
- **JUnit 5 + Testcontainers (Postgres)** — real integration tests.
- **Maven** — build; **Docker / Docker Compose** — local runtime.
- **Jackson** — JSON parsing; **Bucket4j** (or a hand-rolled token bucket) —
  per-host rate limiting.

## Architecture / components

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

Package layout (Maven, `com.rolecall`):
- `ingest/` — scheduler, ingestion service, worker pool, rate limiter, HTTP client wrapper
- `provider/` — `ProviderAdapter` interface + `GreenhouseAdapter`, `LeverAdapter`, `AshbyAdapter` (port the normalization already written in the tracker's TS adapters)
- `job/` — `Job` entity, repository, `JobUpsertService`, `JobSearchService`, `JobSearchController`
- `pool/` — `BoardPool` entity, repository, seeding, admin endpoints
- `config/` — Spring config, API-key filter, properties

## Data model (Postgres)

### `board_pool`
- `id` (pk)
- `provider` — enum: `GREENHOUSE | LEVER | ASHBY`
- `token` — company slug on that provider
- `active` (bool) — included in the fetch rotation
- `etag` / `last_modified` (nullable) — for conditional requests
- `content_hash` (nullable) — hash of the last response body (skip unchanged)
- `last_fetched_at` — last attempt of any kind
- `last_parsed_at` (nullable) — last time the response was actually parsed and
  upserted (NOT bumped on 304/hash-skip). **Expiry is keyed off this** — see
  the expiry step below.
- `last_success_at`, `consecutive_failures` (int)
- `status` — `OK | ERROR | DEAD` (DEAD after N consecutive failures → dropped from rotation)
- unique `(provider, token)`

### `jobs`
- `id` (pk)
- `provider`, `company_token`, `external_id` — dedupe key `(provider, company_token, external_id)` (unique)
- `company_name`, `title`, `location` (nullable)
- `url`
- `description` (text, plain) — de-HTML'd, **capped at ~20k chars** (storage
  guard at scale); used for search, not returned in full by the list endpoint
- `department`, `team` (nullable)
- `posted_at` (nullable timestamptz)
- `first_seen_at`, `last_seen_at` (timestamptz)
- `closed_at` (nullable) — set when the job stops appearing on its board;
  **cleared (reopened) if the job reappears** in a later parse
- `search_vector` (tsvector) — a Postgres **`GENERATED ALWAYS AS ... STORED`**
  column from title (weight A) + department/team (B) + description (C), so it
  can never drift from the row's content (no app-side recompute)
- GIN index on `search_vector`; btree indexes on `posted_at`, `closed_at`, `(provider, company_token)`

## Ingestion pipeline

Triggered by `@Scheduled` (configurable cron). **v1 cadence is deliberately
simple: one daily sweep of all active boards, staggered across a window** by
the rate limiter — no per-board adaptive frequency (that's a future
optimization; at 2–3k boards with conditional requests a flat daily sweep is
cheap).

1. **Select boards** — all `active`, non-`DEAD` boards.
2. **Fetch concurrently** — submit each board to a virtual-thread executor,
   gated by a **per-host semaphore** (≤ N in-flight per provider host) and a
   **per-host token-bucket rate limiter**.
3. **Conditional request** — send `If-None-Match`/`If-Modified-Since` from the
   board's stored `etag`/`last_modified`. On `304`, or when the response body's
   hash equals `content_hash`, **skip parsing/upsert entirely** — bump only
   `last_fetched_at`, and crucially do NOT touch `last_parsed_at` (see Expire).
   Greenhouse is fetched with `?content=true` for descriptions.
4. **Normalize** — the matching provider adapter maps the raw JSON to
   `NormalizedPosting { externalId, title, location, url, postedAt, description,
   department, team }`. Entries missing a required field are dropped.
5. **Upsert** — for each posting, upsert into `jobs` by the dedupe key; set
   `last_seen_at = now`; clear `closed_at` if it was set (job reappeared). New
   rows get `first_seen_at`. (`search_vector` updates itself — generated
   column.) Then set the board's `last_parsed_at = now`.
6. **Expire** — ONLY for boards that were parsed in this run (fresh 200, not a
   304/hash-skip): the board's jobs with `last_seen_at < last_parsed_at` get
   `closed_at = now` (they left the board). Skipped-unchanged boards are never
   expired against — their jobs are still live even though nothing was
   re-parsed. *This interaction is the reason `last_parsed_at` exists;
   expiring against skipped boards would mass-close every unchanged board's
   jobs.*
7. **Retry/backoff** — on 429/5xx, exponential backoff + jitter, honor
   `Retry-After`; increment `consecutive_failures` on hard failure; a board that
   crosses the failure threshold is marked `DEAD` and dropped from rotation.
8. **Isolation** — one board's failure never aborts the run (per-board
   try/catch), mirroring the tracker's cron design.

### Seeding the pool
A one-time (and re-runnable) seeder imports company tokens from a public OSS
directory (e.g. the token lists maintained by existing aggregators such as
job-board-aggregator / OpenPostings / jobber). The chosen source's license MUST
be checked and attributed in the README. Seeding is idempotent (upsert by
`(provider, token)`). v1 seeds ~2–3k tokens; the same path bulk-imports 20k+
later. An admin endpoint allows manual add/remove.

## Search API (the contract)

Stateless, versioned under `/v1`. API-key auth via a header (`X-Api-Key`),
validated by a Spring filter using a **constant-time comparison**; the key is a
configured secret shared with the tracker. **The tracker must call rolecall
server-side only** (a Next.js route handler or Convex action) — the key never
reaches a browser. Server-to-server means no CORS surface.

### `GET /v1/jobs`
Query params:
- `include` — comma-separated keywords; matched against `search_vector`
  (full-text), contributing to relevance rank. Empty = match all.
- `exclude` — comma-separated; excluded when present in the **title** (precise,
  mirrors tracker semantics).
- `location` — comma-separated; at least one must appear in `location`.
- `since` — e.g. `7d`, `30d`, or an ISO date; filters `posted_at` (falls back
  to `first_seen_at` when a board omits a date).
- `openOnly` — default true; excludes rows with `closed_at` set.
- `page`, `pageSize` — pagination (cap `pageSize`, e.g. 50).

Behavior (hybrid):
1. Full-text query from `include` terms: each term runs through
   `websearch_to_tsquery('english', term)` (correctly handles multi-word
   phrases like "full stack"), OR'd together; matched against `search_vector`
   and ranked with `ts_rank` → `score`. **Bonus over the tracker's substring
   matcher: the English stemmer unifies word forms — `engineering`,
   `engineers`, and `engineer` all match each other.**
2. Apply `exclude` (case-insensitive title match), `location`, `since`,
   `openOnly` as SQL filters.
3. Order by `score` desc, then `posted_at` desc.

Response:
```json
{
  "jobs": [
    { "id", "company": "Acme", "provider": "greenhouse", "title": "...",
      "location": "Remote - US", "url": "...", "postedAt": "2026-07-18",
      "score": 0.83, "matched": ["react","typescript"] }
  ],
  "page": 1, "pageSize": 50, "total": 214, "hasMore": true
}
```
`matched` = which `include` terms hit (for the tracker's chips). Full
`description` is NOT returned by the list endpoint (kept lean).

### Health & metrics
**Spring Boot Actuator** (idiomatic, stronger showcase than hand-rolled):
`/actuator/health` for liveness/readiness (DB check included), plus a small
custom health contributor exposing last successful sweep time, pool size, and
open-job count. `/actuator/metrics` comes free.

### Admin (API-key gated)
- `POST /v1/admin/boards` — add a board `{provider, token}`.
- `DELETE /v1/admin/boards/{id}` — remove/deactivate.
- `POST /v1/admin/ingest` — trigger a sweep now (also how tests/dev verify).

## Configuration / runtime

- `docker-compose.yml` — `rolecall` (Spring Boot, port 8080) + `postgres`.
- Env/`application.yml`: DB URL/creds, `ROLECALL_API_KEY`, per-host
  concurrency + rate-limit settings, ingestion cron/cadence, seed source path.
- `./mvnw spring-boot:run` for non-Docker dev against a local Postgres.

## Testing strategy

- **Adapter unit tests** — each provider adapter against fixture JSON (port the
  tracker's adapter tests), including the drop-malformed and de-HTML cases.
- **Search tests (Testcontainers Postgres)** — seed jobs, assert hybrid
  behavior: relevance ranking, exclude-by-title, location filter, `since`,
  `openOnly`, pagination.
- **Upsert/expire tests (Testcontainers)** — dedupe on re-ingest; `closed_at`
  set when a job disappears from a parsed run; **a 304/hash-skipped board's
  jobs are NOT expired** (the `last_parsed_at` interaction — regression test
  for the design's trickiest edge); reopened (`closed_at` cleared) when a job
  reappears; `search_vector` populated by the generated column.
- **Rate-limiter/backoff unit tests** — token bucket honors limits; backoff
  schedule; DEAD after threshold.
- **API tests** — `GET /v1/jobs` param parsing, API-key filter (401 without key).

## Out of scope (future phases)

- **Scale to 20k+** boards (v1 proves the pipeline at 2–3k; conditional requests
  + staggering are designed to reach 20k without a rewrite).
- **Adaptive per-board cadence** (fetch active/changing boards more often than
  dormant ones) — v1 uses a flat daily sweep.
- **Proxies / rotating egress IPs** — only if a provider starts IP-blocking.
- **Redis cache / CDN** in front of the search API (serving-side optimization).
- **Deployment** to a real host (Fly.io/Railway + managed Postgres) — a
  separate milestone; local-first for now.
- **Additional ATS providers** (Workday, Rippling, etc.).
- **The tracker's Discover view** — Project B, its own spec/plan.

## Success criteria (v1)

- `docker-compose up` brings up rolecall + Postgres; Flyway migrates.
- Seeder loads ~2–3k boards across all three providers.
- A scheduled (and manual) ingestion sweep fetches due boards concurrently,
  politely (rate-limited, conditional requests), upserts jobs, expires vanished
  ones, and never aborts on a single board failure.
- `GET /v1/jobs?include=react,node&exclude=senior&location=remote&since=7d`
  returns relevance-ranked, open, matching jobs with scores and `matched`
  terms, behind API-key auth.
- An unchanged board (304/hash-skip) costs near-zero work and never
  mass-closes its jobs.
- Tests pass (`mvn test`) with Testcontainers.
