package com.ledgerline.api;

import com.ledgerline.trade.Trade;
import java.math.BigDecimal;
import java.time.LocalDate;

public record TradeResponse(
        Long id,
        String tradeRef,
        String idempotencyKey,
        String counterparty,
        String instrument,
        String side,
        BigDecimal quantity,
        BigDecimal price,
        String currency,
        LocalDate tradeDate,
        LocalDate settlementDate,
        String status,
        Long captureJournalEntryId,
        Long settlementJournalEntryId,
        String failureReason
) {
    public static TradeResponse from(Trade t) {
        return new TradeResponse(
                t.getId(), t.getTradeRef(), t.getIdempotencyKey(), t.getCounterparty(), t.getInstrument(),
                t.getSide().name(), t.getQuantity(), t.getPrice(), t.getCurrency(), t.getTradeDate(),
                t.getSettlementDate(), t.getStatus().name(), t.getCaptureJournalEntryId(),
                t.getSettlementJournalEntryId(), t.getFailureReason());
    }
}
