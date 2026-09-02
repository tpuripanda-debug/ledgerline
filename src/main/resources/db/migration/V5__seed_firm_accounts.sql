-- The firm's own book. Per-counterparty receivable/payable/suspense
-- sub-accounts are created lazily by AccountService on first use.
INSERT INTO accounts (account_number, account_type, owner, currency, balance) VALUES
    ('FIRM-CASH-USD',       'CASH',       'FIRM', 'USD', 100000000),
    ('FIRM-SECURITIES-USD', 'SECURITIES', 'FIRM', 'USD', 0),
    ('FIRM-SUSPENSE-USD',   'SUSPENSE',   'FIRM', 'USD', 0);
