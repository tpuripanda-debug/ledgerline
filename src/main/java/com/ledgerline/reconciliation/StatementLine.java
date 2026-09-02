package com.ledgerline.reconciliation;

import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * One row from a counterparty statement CSV. Expected header:
 * {@code trade_ref,instrument,side,quantity,price,settlement_date}
 */
public record StatementLine(
        String tradeRef,
        String instrument,
        String side,
        BigDecimal quantity,
        BigDecimal price,
        LocalDate settlementDate
) {
}
