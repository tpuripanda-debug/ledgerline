package com.ledgerline.api;

import com.ledgerline.ledger.Posting;
import java.math.BigDecimal;

public record PostingResponse(
        Long id,
        Long journalEntryId,
        String accountNumber,
        String direction,
        BigDecimal amount,
        String currency
) {
    public static PostingResponse from(Posting p) {
        return new PostingResponse(p.getId(), p.getJournalEntry().getId(), p.getAccount().getAccountNumber(),
                p.getDirection().name(), p.getAmount(), p.getCurrency());
    }
}
