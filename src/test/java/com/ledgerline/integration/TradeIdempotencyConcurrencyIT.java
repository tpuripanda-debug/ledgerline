package com.ledgerline.integration;

import static org.assertj.core.api.Assertions.assertThat;

import com.ledgerline.ledger.PostingRepository;
import com.ledgerline.trade.Trade;
import com.ledgerline.trade.TradeMessage;
import com.ledgerline.trade.TradeRepository;
import com.ledgerline.trade.TradeService;
import com.ledgerline.trade.TradeSide;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * Proves the resume claim: "idempotency keys ... make a replayed trade
 * message impossible to double-book." Fires the SAME inbound trade message
 * (same idempotency key) from N threads simultaneously against a real
 * Postgres instance and asserts exactly one trade row and exactly one
 * balanced set of capture postings exist afterward, and that every thread
 * observed the same trade id.
 */
class TradeIdempotencyConcurrencyIT extends AbstractIntegrationTest {

    private static final int CONCURRENCY = 20;

    @Autowired
    private TradeService tradeService;
    @Autowired
    private TradeRepository tradeRepository;
    @Autowired
    private PostingRepository postingRepository;

    @Test
    void replayingTheSameTradeMessageConcurrentlyBooksExactlyOnce() throws Exception {
        TradeMessage message = new TradeMessage(
                "idem-concurrency-" + System.nanoTime(),
                "TRD-CONC-" + System.nanoTime(),
                "MORGAN-STANLEY",
                "TSLA",
                TradeSide.BUY,
                new BigDecimal("500"),
                new BigDecimal("245.50"),
                "USD",
                LocalDate.of(2026, 9, 1));

        ExecutorService pool = Executors.newFixedThreadPool(CONCURRENCY);
        CountDownLatch startGate = new CountDownLatch(1);
        List<AtomicReference<Long>> results = IntStream.range(0, CONCURRENCY)
                .mapToObj(i -> new AtomicReference<Long>())
                .collect(Collectors.toList());

        List<Future<?>> futures = new java.util.ArrayList<>();
        for (int i = 0; i < CONCURRENCY; i++) {
            int idx = i;
            futures.add(pool.submit(() -> {
                try {
                    startGate.await();
                    Trade trade = tradeService.submit(message);
                    results.get(idx).set(trade.getId());
                } catch (Exception e) {
                    throw new RuntimeException(e);
                }
            }));
        }

        startGate.countDown();
        for (Future<?> f : futures) {
            f.get(30, TimeUnit.SECONDS);
        }
        pool.shutdown();
        pool.awaitTermination(10, TimeUnit.SECONDS);

        // Every thread must have observed the same trade id.
        Set<Long> distinctIds = results.stream().map(AtomicReference::get).collect(Collectors.toSet());
        assertThat(distinctIds).hasSize(1);

        // Exactly one trade row exists for this idempotency key.
        List<Trade> allTrades = tradeRepository.findAll().stream()
                .filter(t -> t.getIdempotencyKey().equals(message.idempotencyKey()))
                .toList();
        assertThat(allTrades).hasSize(1);

        Trade trade = allTrades.get(0);
        assertThat(trade.getCaptureJournalEntryId()).isNotNull();

        // Exactly one balanced posting pair booked for the capture entry -
        // not N pairs from N racing threads.
        var postings = postingRepository.findAllByJournalEntryIdOrderByIdAsc(trade.getCaptureJournalEntryId());
        assertThat(postings).hasSize(2);
        var debits = postings.stream().filter(p -> p.getDirection() == com.ledgerline.ledger.Direction.DEBIT)
                .map(com.ledgerline.ledger.Posting::getAmount).reduce(BigDecimal.ZERO, BigDecimal::add);
        var credits = postings.stream().filter(p -> p.getDirection() == com.ledgerline.ledger.Direction.CREDIT)
                .map(com.ledgerline.ledger.Posting::getAmount).reduce(BigDecimal.ZERO, BigDecimal::add);
        assertThat(debits).isEqualByComparingTo(credits);
        assertThat(debits).isEqualByComparingTo(trade.notional());
    }
}
