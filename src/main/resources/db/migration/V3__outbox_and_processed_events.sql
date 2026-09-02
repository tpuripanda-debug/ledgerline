-- needed for gen_random_uuid()
CREATE EXTENSION IF NOT EXISTS pgcrypto;

-- Transactional outbox: the producing service writes here in the SAME
-- transaction as the business change, so publish is atomic with the write.
CREATE TABLE outbox_events (
    id              UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    aggregate_type  VARCHAR(64)     NOT NULL,
    aggregate_id    VARCHAR(64)     NOT NULL,
    event_type      VARCHAR(64)     NOT NULL,
    topic           VARCHAR(128)    NOT NULL,
    payload         TEXT            NOT NULL,
    published       BOOLEAN         NOT NULL DEFAULT FALSE,
    published_at    TIMESTAMPTZ     NULL,
    attempts        INT             NOT NULL DEFAULT 0,
    created_at      TIMESTAMPTZ     NOT NULL DEFAULT now()
);

CREATE INDEX idx_outbox_unpublished ON outbox_events (created_at) WHERE NOT published;

-- Consumer-side idempotency: dedupe by event id so replays / at-least-once
-- redelivery from the relay never double-apply an event downstream.
CREATE TABLE processed_events (
    event_id        UUID PRIMARY KEY,
    consumer_name   VARCHAR(64) NOT NULL,
    processed_at    TIMESTAMPTZ NOT NULL DEFAULT now()
);
