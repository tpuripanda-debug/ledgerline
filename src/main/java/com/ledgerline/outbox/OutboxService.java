package com.ledgerline.outbox;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.UUID;
import org.springframework.stereotype.Service;

/**
 * Writes an outbox row. Callers invoke this from inside their own
 * {@code @Transactional} business method (e.g. {@code TradeService#submit})
 * so the outbox insert commits atomically with the business write — that
 * atomicity is the entire point of the pattern: there is no window where
 * the trade is committed but the event is definitely lost, or vice versa.
 */
@Service
public class OutboxService {

    private final OutboxEventRepository outboxEventRepository;
    private final ObjectMapper objectMapper;

    public OutboxService(OutboxEventRepository outboxEventRepository, ObjectMapper objectMapper) {
        this.outboxEventRepository = outboxEventRepository;
        this.objectMapper = objectMapper;
    }

    public OutboxEvent write(UUID eventId, String aggregateType, String aggregateId, String eventType, String topic, Object payload) {
        try {
            String json = objectMapper.writeValueAsString(payload);
            OutboxEvent event = new OutboxEvent(eventId, aggregateType, aggregateId, eventType, topic, json);
            return outboxEventRepository.save(event);
        } catch (Exception e) {
            throw new IllegalStateException("Failed to serialize outbox payload for " + eventType, e);
        }
    }
}
