package com.ledgerline.api;

import com.ledgerline.ledger.Account;
import java.math.BigDecimal;

public record AccountResponse(
        Long id,
        String accountNumber,
        String accountType,
        String owner,
        String currency,
        BigDecimal balance,
        Long version
) {
    public static AccountResponse from(Account a) {
        return new AccountResponse(a.getId(), a.getAccountNumber(), a.getAccountType().name(), a.getOwner(),
                a.getCurrency(), a.getBalance(), a.getVersion());
    }
}
