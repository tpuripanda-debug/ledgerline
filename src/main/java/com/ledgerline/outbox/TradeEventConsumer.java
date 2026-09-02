package com.ledgerline.outbox;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.support.Acknowledgment;
import org.springframework.stereotype.Component;

/**
 * Downstream consumer of {@code ledgerline.trade-events}. Represents the
 * kind of consumer a settlement-notification, reporting, or client-facing
 * service would run against this stream. Every event is deduped by id via
 * {@link EventDeduplicationService} before being "applied" (here: logged),
 * which is what makes redelivery from the at-least-once outbox relay safe.
 */
@Component
public class TradeEventConsumer {

    private static final Logger log = LoggerFactory.getLogger(TradeEventConsumer.class);
    private static final String CONSUMER_NAME = "trade-event-log";

    private final EventDeduplicationService deduplicationService;
    private final ObjectMapper objectMapper;

    public TradeEventConsumer(EventDeduplicationService deduplicationService, ObjectMapper objectMapper) {
        this.deduplicationService = deduplicationService;
        this.objectMapper = objectMapper;
    }

    @KafkaListener(topics = "${ledgerline.outbox.topic:ledgerline.trade-events}")
    public void onMessage(String message, Acknowledgment acknowledgment) {
        TradeEventPayload payload;
        try {
            payload = objectMapper.readValue(message, TradeEventPayload.class);
        } catch (Exception e) {
            // Poison message: ack anyway so it doesn't block the partition
            // forever; a production consumer would route this to a DLT.
            log.error("Unparseable trade event message, skipping: {}", message, e);
            acknowledgment.acknowledge();
            return;
        }

        boolean firstDelivery = deduplicationService.tryClaim(payload.eventId(), CONSUMER_NAME);
        if (firstDelivery) {
            log.info("Applied trade event {} type={} tradeRef={} status={}",
                    payload.eventId(), payload.eventType(), payload.tradeRef(), payload.status());
        } else {
            log.info("Skipped duplicate delivery of trade event {}", payload.eventId());
        }
        acknowledgment.acknowledge();
    }
}
