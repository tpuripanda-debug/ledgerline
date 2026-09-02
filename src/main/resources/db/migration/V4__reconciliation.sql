-- One run per counterparty-statement ingest.
CREATE TABLE reconciliation_runs (
    id              BIGSERIAL PRIMARY KEY,
    counterparty    VARCHAR(128) NOT NULL,
    statement_date  DATE NOT NULL,
    line_count      INT NOT NULL DEFAULT 0,
    break_count     INT NOT NULL DEFAULT 0,
    run_at          TIMESTAMPTZ NOT NULL DEFAULT now()
);

-- One row per break the diff engine found. Everything the exception queue
-- API serves comes from here.
CREATE TABLE reconciliation_breaks (
    id                  BIGSERIAL PRIMARY KEY,
    run_id              BIGINT NOT NULL REFERENCES reconciliation_runs(id),
    trade_ref            VARCHAR(64) NULL,
    break_type          VARCHAR(16) NOT NULL CHECK (break_type IN ('TIMING', 'PRICE', 'QUANTITY', 'MISSING_LEG', 'UNMATCHED')),
    severity            VARCHAR(16) NOT NULL CHECK (severity IN ('LOW', 'MEDIUM', 'HIGH', 'CRITICAL')),
    internal_value       VARCHAR(256) NULL,
    external_value       VARCHAR(256) NULL,
    description          VARCHAR(512) NOT NULL,
    status               VARCHAR(16) NOT NULL DEFAULT 'OPEN' CHECK (status IN ('OPEN', 'RESOLVED')),
    detected_at           TIMESTAMPTZ NOT NULL DEFAULT now(),
    resolved_at           TIMESTAMPTZ NULL
);

CREATE INDEX idx_recon_breaks_status ON reconciliation_breaks (status);
CREATE INDEX idx_recon_breaks_type ON reconciliation_breaks (break_type);
CREATE INDEX idx_recon_breaks_run ON reconciliation_breaks (run_id);
