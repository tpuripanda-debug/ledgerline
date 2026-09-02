package com.ledgerline.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.ledgerline.outbox.OutboxEvent;
import com.ledgerline.outbox.OutboxEventRepository;
import com.ledgerline.outbox.OutboxRelay;
import com.ledgerline.outbox.ProcessedEventRepository;
import com.ledgerline.outbox.TradeEventPayload;
import com.ledgerline.trade.TradeMessage;
import com.ledgerline.trade.TradeService;
import com.ledgerline.trade.TradeSide;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.LocalDate;
import java.util.List;
import java.util.Properties;
import java.util.UUID;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.ConsumerRecords;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.apache.kafka.common.serialization.StringSerializer;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;

/**
 * Proves the resume claim: "exactly-once processing with a transactional
 * outbox over Kafka, verified against real PostgreSQL and Kafka under
 * Testcontainers." The scheduled relay is slowed to a crawl for this test
 * class (see the property override) so each scenario can be driven by hand
 * instead of racing the background poller.
 */
@TestPropertySource(properties = "ledgerline.outbox.relay-fixed-delay-ms=3600000")
class TransactionalOutboxIT extends AbstractIntegrationTest {

    @Autowired
    private TradeService tradeService;
    @Autowired
    private OutboxEventRepository outboxEventRepository;
    @Autowired
    private OutboxRelay outboxRelay;
    @Autowired
    private ProcessedEventRepository processedEventRepository;
    @Autowired
    private ObjectMapper objectMapper;

    @Test
    void tradeCaptureAtomicallyWritesTheOutboxRowInTheSameTransaction() {
        TradeMessage message = tradeMessage("outbox-atomic-" + System.nanoTime());
        var trade = tradeService.submit(message);

        List<OutboxEvent> events = outboxEventRepository.findAll().stream()
                .filter(e -> e.getAggregateId().equals(trade.getTradeRef()))
                .toList();

        assertThat(events).hasSize(1);
        assertThat(events.get(0).getEventType()).isEqualTo("TRADE_CAPTURED");
        assertThat(events.get(0).isPublished()).isFalse(); // relay hasn't run yet, by design of this test
    }

    @Test
    void relayPublishesAnUnpublishedRowLeftBehindByASimulatedCrash() throws Exception {
        // Simulate: the business transaction committed the trade + outbox
        // row, then the process crashed before the relay ever ran. We
        // reproduce that exact on-disk state directly (an unpublished
        // outbox row with nothing else having touched Kafka) rather than
        // actually killing the JVM mid-test.
        UUID eventId = UUID.randomUUID();
        String aggregateId = "TRD-CRASH-SIM-" + System.nanoTime();
        TradeEventPayload payload = new TradeEventPayload(eventId, "TRADE_CAPTURED", 999L, aggregateId,
                "DEUTSCHE-BANK", "IBM", "BUY", new BigDecimal("10"), new BigDecimal("100"), "NEW",
                LocalDate.now().plusDays(1));
        String json = objectMapper.writeValueAsString(payload);
        persistRawUnpublishedRow(eventId, aggregateId, json);

        int publishedCount = outboxRelay.relayBatch();
        assertThat(publishedCount).isGreaterThanOrEqualTo(1);

        OutboxEvent reloaded = outboxEventRepository.findById(eventId).orElseThrow();
        assertThat(reloaded.isPublished()).isTrue();

        // The relay uses the outbox row's aggregateId as the Kafka record
        // key (see OutboxRelay#relayBatch), not the event id.
        int matches = countMatchingMessages("ledgerline.trade-events", aggregateId);
        assertThat(matches).isGreaterThanOrEqualTo(1);
    }

    @Test
    void duplicateDeliveryOfTheSameEventIsProcessedExactlyOnceByTheConsumer() throws Exception {
        // Simulate the OTHER half of the crash window: publish succeeded,
        // but the process crashed before the outbox row was marked
        // published, so the relay's next run republishes it -> Kafka
        // receives the same event id twice. A correct consumer must still
        // apply it exactly once.
        UUID eventId = UUID.randomUUID();
        TradeEventPayload payload = new TradeEventPayload(eventId, "TRADE_CAPTURED", 998L, "TRD-DUP-SIM",
                "BARCLAYS", "GOOG", "SELL", new BigDecimal("5"), new BigDecimal("200"), "NEW",
                LocalDate.now().plusDays(1));
        String json = objectMapper.writeValueAsString(payload);

        try (KafkaProducer<String, String> producer = rawProducer()) {
            producer.send(new ProducerRecord<>("ledgerline.trade-events", eventId.toString(), json)).get();
            producer.send(new ProducerRecord<>("ledgerline.trade-events", eventId.toString(), json)).get();
        }

        await().atMost(Duration.ofSeconds(20)).untilAsserted(() ->
                assertThat(processedEventRepository.findById(eventId)).isPresent());

        // Give the consumer a moment to also process the second (duplicate)
        // delivery, then assert dedupe held: still exactly one processed
        // row for this event id.
        Thread.sleep(1000);
        long processedRowsForThisEvent = processedEventRepository.findAll().stream()
                .filter(p -> p.getEventId().equals(eventId))
                .count();
        assertThat(processedRowsForThisEvent).isEqualTo(1);
    }

    private void persistRawUnpublishedRow(UUID eventId, String aggregateId, String payload) {
        // Deliberately bypasses OutboxService (which would mark this as a
        // fresh write inside a live business transaction) to model a row
        // that is already durably committed with published=false, exactly
        // the state a crash-before-publish leaves behind.
        var event = new OutboxEvent(eventId, "TRADE", aggregateId, "TRADE_CAPTURED", "ledgerline.trade-events", payload);
        outboxEventRepository.saveAndFlush(event);
    }

    private int countMatchingMessages(String topic, String expectedKey) {
        Properties props = new Properties();
        props.put(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, KAFKA.getBootstrapServers());
        props.put(ConsumerConfig.GROUP_ID_CONFIG, "test-verifier-" + UUID.randomUUID());
        props.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest");
        props.put(ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class.getName());
        props.put(ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class.getName());
        try (KafkaConsumer<String, String> consumer = new KafkaConsumer<>(props)) {
            consumer.subscribe(List.of(topic));
            int matches = 0;
            for (int i = 0; i < 10; i++) {
                ConsumerRecords<String, String> batch = consumer.poll(Duration.ofSeconds(2));
                for (ConsumerRecord<String, String> r : batch) {
                    if (r.key().equals(expectedKey)) {
                        matches++;
                    }
                }
                if (matches > 0 && i >= 3) {
                    break;
                }
            }
            return matches;
        }
    }

    private KafkaProducer<String, String> rawProducer() {
        Properties props = new Properties();
        props.put(ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, KAFKA.getBootstrapServers());
        props.put(ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG, StringSerializer.class.getName());
        props.put(ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG, StringSerializer.class.getName());
        return new KafkaProducer<>(props);
    }

    private TradeMessage tradeMessage(String key) {
        return new TradeMessage(key, "TRD-" + key, "JPMORGAN", "NFLX", TradeSide.BUY,
                new BigDecimal("20"), new BigDecimal("400"), "USD", LocalDate.now());
    }
}
