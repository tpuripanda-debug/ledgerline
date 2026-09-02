package com.ledgerline.trade;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.math.BigDecimal;
import java.time.LocalDate;

/** Inbound trade capture message. {@code idempotencyKey} must be unique per logical trade event. */
public record TradeMessage(
        @NotBlank String idempotencyKey,
        @NotBlank String tradeRef,
        @NotBlank String counterparty,
        @NotBlank String instrument,
        @NotNull TradeSide side,
        @NotNull @DecimalMin(value = "0.000001") BigDecimal quantity,
        @NotNull @DecimalMin(value = "0.000001") BigDecimal price,
        @NotBlank String currency,
        @NotNull LocalDate tradeDate
) {
}
