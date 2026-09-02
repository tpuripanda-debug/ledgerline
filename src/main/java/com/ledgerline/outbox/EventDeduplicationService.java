package com.ledgerline.outbox;

import java.util.UUID;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Consumer-side idempotency guard. {@link #tryClaim} inserts a row keyed by
 * the event id; the unique constraint means only the first caller for a
 * given event id ever gets {@code true}. Combined with the at-least-once
 * delivery from {@link OutboxRelay}, calling this before applying an
 * event's side effects is what makes the pipeline exactly-once in
 * observable effect.
 */
@Service
public class EventDeduplicationService {

    private final ProcessedEventRepository processedEventRepository;

    public EventDeduplicationService(ProcessedEventRepository processedEventRepository) {
        this.processedEventRepository = processedEventRepository;
    }

    @Transactional
    public boolean tryClaim(UUID eventId, String consumerName) {
        if (processedEventRepository.existsById(eventId)) {
            return false;
        }
        try {
            processedEventRepository.saveAndFlush(new ProcessedEvent(eventId, consumerName));
            return true;
        } catch (DataIntegrityViolationException raceLost) {
            return false;
        }
    }
}
