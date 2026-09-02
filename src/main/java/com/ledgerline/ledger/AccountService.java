package com.ledgerline.ledger;

import org.springframework.stereotype.Service;

/**
 * Resolves (creating on first use) the fixed firm accounts and the
 * per-counterparty receivable/payable sub-accounts that trade postings hit.
 * Account numbers are deterministic ({@code <TYPE>-<OWNER>-<CCY>}).
 *
 * <p>Account lookup/creation runs inside the caller's transaction (trade
 * capture / settlement). If two brand-new trades for the *same new
 * counterparty* race on the very first trade ever booked against it, the
 * unique constraint on {@code account_number} aborts the losing
 * transaction; because that failure happens before the trade's idempotency
 * key is committed, the caller's retry (same idempotency key) simply
 * re-runs and succeeds once the account exists. This keeps the invariant
 * "an account is only ever created and read inside one transaction's
 * persistence context" instead of juggling detached entities across a
 * suspended transaction.
 */
@Service
public class AccountService {

    private final AccountRepository accountRepository;

    public AccountService(AccountRepository accountRepository) {
        this.accountRepository = accountRepository;
    }

    public Account firmCash(String currency) {
        return getOrCreate("FIRM-CASH-" + currency, AccountType.CASH, "FIRM", currency);
    }

    public Account firmSecurities(String currency) {
        return getOrCreate("FIRM-SECURITIES-" + currency, AccountType.SECURITIES, "FIRM", currency);
    }

    public Account counterpartyReceivable(String counterparty, String currency) {
        return getOrCreate("RECEIVABLE-" + counterparty + "-" + currency, AccountType.RECEIVABLE, counterparty, currency);
    }

    public Account counterpartyPayable(String counterparty, String currency) {
        return getOrCreate("PAYABLE-" + counterparty + "-" + currency, AccountType.PAYABLE, counterparty, currency);
    }

    public Account getOrCreate(String accountNumber, AccountType type, String owner, String currency) {
        return accountRepository.findByAccountNumber(accountNumber)
                .orElseGet(() -> accountRepository.save(new Account(accountNumber, type, owner, currency)));
    }
}
