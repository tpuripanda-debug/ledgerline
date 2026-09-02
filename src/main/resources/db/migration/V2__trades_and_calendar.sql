-- Business calendar: weekends are handled in code; explicit holidays live here
-- so the T+1 settlement-date calculator can skip them too.
CREATE TABLE business_holidays (
    holiday_date    DATE PRIMARY KEY,
    description     VARCHAR(128) NOT NULL
);

INSERT INTO business_holidays (holiday_date, description) VALUES
    ('2026-01-01', 'New Year''s Day'),
    ('2026-01-19', 'Martin Luther King Jr. Day'),
    ('2026-02-16', 'Washington''s Birthday'),
    ('2026-04-03', 'Good Friday'),
    ('2026-05-25', 'Memorial Day'),
    ('2026-06-19', 'Juneteenth'),
    ('2026-07-03', 'Independence Day (observed)'),
    ('2026-09-07', 'Labor Day'),
    ('2026-11-26', 'Thanksgiving Day'),
    ('2026-12-25', 'Christmas Day');

-- The trade lifecycle: NEW -> AFFIRMED -> SETTLING -> SETTLED, with
-- FAILED / CANCELLED as terminal-abort states from any non-terminal status.
CREATE TABLE trades (
    id                  BIGSERIAL PRIMARY KEY,
    trade_ref           VARCHAR(64)     NOT NULL UNIQUE,      -- business trade id (matches counterparty statements)
    idempotency_key     VARCHAR(128)    NOT NULL UNIQUE,       -- inbound-message dedupe key
    counterparty        VARCHAR(128)    NOT NULL,
    instrument           VARCHAR(64)     NOT NULL,
    side                VARCHAR(4)      NOT NULL CHECK (side IN ('BUY', 'SELL')),
    quantity            NUMERIC(20, 6)  NOT NULL CHECK (quantity > 0),
    price               NUMERIC(20, 6)  NOT NULL CHECK (price > 0),
    currency            VARCHAR(8)      NOT NULL DEFAULT 'USD',
    trade_date          DATE            NOT NULL,
    settlement_date      DATE            NOT NULL,
    status              VARCHAR(16)     NOT NULL DEFAULT 'NEW'
                            CHECK (status IN ('NEW', 'AFFIRMED', 'SETTLING', 'SETTLED', 'FAILED', 'CANCELLED')),
    capture_journal_entry_id   BIGINT NULL REFERENCES journal_entries(id),
    settlement_journal_entry_id BIGINT NULL REFERENCES journal_entries(id),
    failure_reason       VARCHAR(256) NULL,
    version              BIGINT NOT NULL DEFAULT 0,             -- optimistic lock
    created_at            TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at            TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE INDEX idx_trades_status ON trades (status);
CREATE INDEX idx_trades_settlement_date ON trades (settlement_date);
CREATE INDEX idx_trades_counterparty ON trades (counterparty);

ALTER TABLE journal_entries
    ADD CONSTRAINT fk_journal_entries_trade FOREIGN KEY (trade_id) REFERENCES trades(id);
