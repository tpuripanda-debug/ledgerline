package com.ledgerline.outbox;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

/**
 * The JSON payload carried by trade-lifecycle outbox events. {@code eventId}
 * is duplicated from the outbox row's id into the payload body (not just the
 * Kafka record key) so a consumer can dedupe purely from the message
 * contents, independent of how it was produced or replayed.
 */
public record TradeEventPayload(
        UUID eventId,
        String eventType,
        Long tradeId,
        String tradeRef,
        String counterparty,
        String instrument,
        String side,
        BigDecimal quantity,
        BigDecimal price,
        String status,
        LocalDate settlementDate
) {
}
