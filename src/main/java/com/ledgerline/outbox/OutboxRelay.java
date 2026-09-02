package com.ledgerline.outbox;

import java.util.List;
import java.util.concurrent.ExecutionException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.SendResult;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Polls unpublished outbox rows and publishes them to Kafka.
 *
 * <p>Failure-mode this exists to close: the business transaction commits
 * (trade + outbox row are durable), then the process crashes before the
 * Kafka publish call ever happens. On restart, the row is still
 * {@code published = false}, so the next poll picks it up and publishes it
 * — nothing is lost. Because publish-then-mark-published is itself two
 * separate steps (a network call to Kafka, then a DB update), a crash
 * between them can cause the same event to be published twice; consumers
 * must dedupe by event id (see {@link EventDeduplicationService}), which is
 * what turns this at-least-once relay into an exactly-once pipeline
 * end-to-end.
 */
@Component
public class OutboxRelay {

    private static final Logger log = LoggerFactory.getLogger(OutboxRelay.class);

    private final OutboxEventRepository outboxEventRepository;
    private final KafkaTemplate<String, String> kafkaTemplate;
    private final int batchSize;

    public OutboxRelay(OutboxEventRepository outboxEventRepository,
                        KafkaTemplate<String, String> kafkaTemplate,
                        @Value("${ledgerline.outbox.batch-size:50}") int batchSize) {
        this.outboxEventRepository = outboxEventRepository;
        this.kafkaTemplate = kafkaTemplate;
        this.batchSize = batchSize;
    }

    @Scheduled(fixedDelayString = "${ledgerline.outbox.relay-fixed-delay-ms:500}")
    public void relay() {
        int published = relayBatch();
        if (published > 0) {
            log.debug("Outbox relay published {} event(s)", published);
        }
    }

    /** Runs one poll-publish-mark cycle; returns the number of events published. Exposed for tests. */
    @Transactional
    public int relayBatch() {
        List<OutboxEvent> batch = outboxEventRepository.lockNextUnpublishedBatch(batchSize);
        int published = 0;
        for (OutboxEvent event : batch) {
            try {
                SendResult<String, String> result = kafkaTemplate
                        .send(event.getTopic(), event.getAggregateId(), event.getPayload())
                        .get();
                event.markPublished();
                published++;
                log.info("Published outbox event {} type={} to {}-{}", event.getId(), event.getEventType(),
                        result.getRecordMetadata().topic(), result.getRecordMetadata().partition());
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                event.incrementAttempts();
                log.warn("Interrupted publishing outbox event {}", event.getId());
            } catch (ExecutionException e) {
                event.incrementAttempts();
                log.error("Failed to publish outbox event {} (attempt {})", event.getId(), event.getAttempts(), e);
            }
        }
        return published;
    }
}
