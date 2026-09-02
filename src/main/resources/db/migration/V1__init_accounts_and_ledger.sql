-- Chart of accounts and the double-entry ledger core.

CREATE TABLE accounts (
    id              BIGSERIAL PRIMARY KEY,
    account_number  VARCHAR(64)     NOT NULL UNIQUE,
    account_type    VARCHAR(32)     NOT NULL CHECK (account_type IN ('CASH', 'SECURITIES', 'RECEIVABLE', 'PAYABLE', 'SUSPENSE')),
    owner           VARCHAR(128)    NOT NULL,           -- 'FIRM' or a counterparty code
    currency        VARCHAR(8)      NOT NULL DEFAULT 'USD',
    balance         NUMERIC(20, 6)  NOT NULL DEFAULT 0,  -- denormalized running balance, maintained transactionally
    version         BIGINT          NOT NULL DEFAULT 0,  -- optimistic lock (JPA @Version)
    created_at      TIMESTAMPTZ     NOT NULL DEFAULT now(),
    updated_at      TIMESTAMPTZ     NOT NULL DEFAULT now()
);

CREATE INDEX idx_accounts_owner_type ON accounts (owner, account_type);

-- A journal entry groups the postings for one economic event (trade capture,
-- settlement, reversal). It must always balance: sum(debits) = sum(credits).
CREATE TABLE journal_entries (
    id              BIGSERIAL PRIMARY KEY,
    entry_type      VARCHAR(32)     NOT NULL CHECK (entry_type IN ('TRADE_CAPTURE', 'SETTLEMENT', 'REVERSAL')),
    trade_id        BIGINT          NULL,                -- FK added in V2 after trades table exists
    description     VARCHAR(256),
    posted_at       TIMESTAMPTZ     NOT NULL DEFAULT now(),
    created_at      TIMESTAMPTZ     NOT NULL DEFAULT now()
);

-- Individual debit/credit lines. A CHECK constraint keeps each line sane;
-- entry-level balance is enforced by the DB trigger below AND re-checked
-- in the service layer (LedgerService#assertBalanced) as a second invariant.
CREATE TABLE postings (
    id                  BIGSERIAL PRIMARY KEY,
    journal_entry_id    BIGINT          NOT NULL REFERENCES journal_entries(id),
    account_id          BIGINT          NOT NULL REFERENCES accounts(id),
    direction           VARCHAR(6)      NOT NULL CHECK (direction IN ('DEBIT', 'CREDIT')),
    amount              NUMERIC(20, 6)  NOT NULL CHECK (amount > 0),
    currency            VARCHAR(8)      NOT NULL DEFAULT 'USD',
    created_at          TIMESTAMPTZ     NOT NULL DEFAULT now()
);

CREATE INDEX idx_postings_journal_entry ON postings (journal_entry_id);
CREATE INDEX idx_postings_account ON postings (account_id);

-- Trigger-level invariant: a journal entry may never be left unbalanced.
-- This runs AFTER each row-level insert/delete on postings and validates
-- the whole entry, deferred to end of statement/transaction is not needed
-- because postings for one entry are always inserted together in one
-- statement batch from the service layer; we validate on each mutation
-- using a constraint trigger so it fires at end of transaction.
CREATE OR REPLACE FUNCTION check_journal_entry_balanced() RETURNS TRIGGER AS $$
DECLARE
    v_journal_entry_id BIGINT;
    v_debits NUMERIC(20,6);
    v_credits NUMERIC(20,6);
BEGIN
    IF TG_OP = 'DELETE' THEN
        v_journal_entry_id := OLD.journal_entry_id;
    ELSE
        v_journal_entry_id := NEW.journal_entry_id;
    END IF;

    SELECT
        COALESCE(SUM(CASE WHEN direction = 'DEBIT' THEN amount ELSE 0 END), 0),
        COALESCE(SUM(CASE WHEN direction = 'CREDIT' THEN amount ELSE 0 END), 0)
    INTO v_debits, v_credits
    FROM postings
    WHERE journal_entry_id = v_journal_entry_id;

    IF v_debits <> v_credits THEN
        RAISE EXCEPTION 'Journal entry % is not balanced: debits=% credits=%',
            v_journal_entry_id, v_debits, v_credits;
    END IF;

    RETURN NULL;
END;
$$ LANGUAGE plpgsql;

-- Deferrable constraint trigger: fires at COMMIT, after all postings for
-- the entry have been inserted in the same transaction.
CREATE CONSTRAINT TRIGGER trg_journal_entry_balanced
    AFTER INSERT OR UPDATE OR DELETE ON postings
    DEFERRABLE INITIALLY DEFERRED
    FOR EACH ROW
    EXECUTE FUNCTION check_journal_entry_balanced();
