CREATE TABLE board_pool (
  id                   BIGSERIAL PRIMARY KEY,
  provider             VARCHAR(16)  NOT NULL CHECK (provider IN ('GREENHOUSE','LEVER','ASHBY')),
  token                VARCHAR(200) NOT NULL,
  company_name         VARCHAR(300) NOT NULL,
  active               BOOLEAN      NOT NULL DEFAULT TRUE,
  etag                 VARCHAR(500),
  last_modified        VARCHAR(100),
  content_hash         VARCHAR(64),
  last_fetched_at      TIMESTAMPTZ,
  last_parsed_at       TIMESTAMPTZ,
  last_success_at      TIMESTAMPTZ,
  consecutive_failures INT          NOT NULL DEFAULT 0,
  status               VARCHAR(8)   NOT NULL DEFAULT 'OK' CHECK (status IN ('OK','ERROR','DEAD')),
  UNIQUE (provider, token)
);

CREATE TABLE jobs (
  id            BIGSERIAL PRIMARY KEY,
  provider      VARCHAR(16)  NOT NULL,
  company_token VARCHAR(200) NOT NULL,
  external_id   VARCHAR(200) NOT NULL,
  company_name  VARCHAR(300) NOT NULL,
  title         TEXT         NOT NULL,
  location      TEXT,
  url           TEXT         NOT NULL,
  description   TEXT,
  department    TEXT,
  team          TEXT,
  posted_at     TIMESTAMPTZ,
  first_seen_at TIMESTAMPTZ  NOT NULL DEFAULT now(),
  last_seen_at  TIMESTAMPTZ  NOT NULL DEFAULT now(),
  closed_at     TIMESTAMPTZ,
  search_vector tsvector GENERATED ALWAYS AS (
    setweight(to_tsvector('english', coalesce(title, '')), 'A') ||
    setweight(to_tsvector('english', coalesce(department, '') || ' ' || coalesce(team, '')), 'B') ||
    setweight(to_tsvector('english', left(coalesce(description, ''), 20000)), 'C')
  ) STORED,
  UNIQUE (provider, company_token, external_id)
);

CREATE INDEX idx_jobs_search  ON jobs USING GIN (search_vector);
CREATE INDEX idx_jobs_posted  ON jobs (posted_at DESC);
CREATE INDEX idx_jobs_closed  ON jobs (closed_at);
CREATE INDEX idx_jobs_board   ON jobs (provider, company_token);
