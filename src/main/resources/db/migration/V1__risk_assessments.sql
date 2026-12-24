CREATE TABLE processed_events (
    event_id uuid PRIMARY KEY,
    processed_at timestamptz NOT NULL
);

CREATE TABLE submission_authors (
    submission_id uuid PRIMARY KEY,
    author_id uuid NOT NULL,
    first_submitted_at timestamptz NOT NULL,
    status text,
    status_changed_at timestamptz
);
CREATE INDEX submission_authors_by_author ON submission_authors (author_id, first_submitted_at);

CREATE TABLE submitted_versions (
    version_id uuid PRIMARY KEY,
    submission_id uuid NOT NULL,
    author_id uuid NOT NULL,
    version_no int NOT NULL CHECK (version_no >= 1),
    content_sha256 char(64) NOT NULL,
    occurred_at timestamptz NOT NULL
);
CREATE INDEX submitted_versions_by_content ON submitted_versions (content_sha256);

CREATE TABLE risk_assessments (
    id uuid PRIMARY KEY,
    submission_id uuid NOT NULL,
    version_id uuid NOT NULL UNIQUE,
    version_no int NOT NULL CHECK (version_no >= 1),
    author_id uuid NOT NULL,
    score smallint NOT NULL CHECK (score BETWEEN 0 AND 100),
    band text NOT NULL CHECK (band IN ('LOW', 'MEDIUM', 'HIGH')),
    partial boolean NOT NULL,
    rules_version text NOT NULL,
    factors jsonb NOT NULL,
    assessed_at timestamptz NOT NULL
);
CREATE INDEX risk_assessments_by_submission ON risk_assessments (submission_id, version_no DESC);

CREATE TABLE risk_outbox (
    id uuid PRIMARY KEY,
    event_key text NOT NULL,
    payload text NOT NULL,
    created_at timestamptz NOT NULL,
    delivered_at timestamptz
);
CREATE INDEX risk_outbox_pending ON risk_outbox (created_at) WHERE delivered_at IS NULL;
