package com.ledgerline.integration;

import static org.assertj.core.api.Assertions.assertThat;

import com.ledgerline.calendar.BusinessCalendar;
import com.ledgerline.ledger.Direction;
import com.ledgerline.ledger.JournalEntryRepository;
import com.ledgerline.ledger.PostingRepository;
import com.ledgerline.trade.SettlementScheduler;
import com.ledgerline.trade.Trade;
import com.ledgerline.trade.TradeMessage;
import com.ledgerline.trade.TradeService;
import com.ledgerline.trade.TradeSide;
import com.ledgerline.trade.TradeStatus;
import java.math.BigDecimal;
import java.time.LocalDate;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * End-to-end trade lifecycle against real Postgres: NEW -> AFFIRMED ->
 * SETTLING -> SETTLED, checking the T+1 settlement-date calculation, that
 * capture and settlement each book a balanced journal entry, and that a
 * cancelled trade's capture postings are reversed.
 */
class TradeLifecycleIT extends AbstractIntegrationTest {

    @Autowired
    private TradeService tradeService;
    @Autowired
    private SettlementScheduler settlementScheduler;
    @Autowired
    private PostingRepository postingRepository;
    @Autowired
    private JournalEntryRepository journalEntryRepository;
    @Autowired
    private BusinessCalendar businessCalendar;

    @Test
    void fullLifecycleCapturesAndSettlesWithBalancedPostings() {
        LocalDate friday = nextFriday();
        TradeMessage message = new TradeMessage(
                "idem-lifecycle-" + System.nanoTime(), "TRD-LIFECYCLE-" + System.nanoTime(),
                "CITADEL", "NVDA", TradeSide.BUY, new BigDecimal("100"), new BigDecimal("900.00"), "USD", friday);

        Trade captured = tradeService.submit(message);
        assertThat(captured.getStatus()).isEqualTo(TradeStatus.NEW);
        // T+1 = the next business day per the calendar (weekend AND holiday
        // aware), not naive calendar-day arithmetic - assert against the
        // same calendar the service itself uses.
        assertThat(captured.getSettlementDate()).isEqualTo(businessCalendar.settlementDateFor(friday));
        assertThat(captured.getSettlementDate()).isAfter(friday);
        assertBalanced(captured.getCaptureJournalEntryId());

        Trade affirmed = tradeService.affirm(captured.getId());
        assertThat(affirmed.getStatus()).isEqualTo(TradeStatus.AFFIRMED);

        int settledCount = settlementScheduler.runOnce(affirmed.getSettlementDate());
        assertThat(settledCount).isEqualTo(1);

        Trade settled = tradeService.get(captured.getId());
        assertThat(settled.getStatus()).isEqualTo(TradeStatus.SETTLED);
        assertThat(settled.getSettlementJournalEntryId()).isNotNull();
        assertBalanced(settled.getSettlementJournalEntryId());
    }

    @Test
    void cancellingACapturedTradeReversesItsPostings() {
        TradeMessage message = new TradeMessage(
                "idem-cancel-" + System.nanoTime(), "TRD-CANCEL-" + System.nanoTime(),
                "BLACKROCK", "AMD", TradeSide.SELL, new BigDecimal("50"), new BigDecimal("150.00"), "USD", LocalDate.now());

        Trade captured = tradeService.submit(message);
        Trade cancelled = tradeService.cancel(captured.getId(), "test cancellation");

        assertThat(cancelled.getStatus()).isEqualTo(TradeStatus.CANCELLED);

        // Two journal entries exist for this trade: the original capture
        // and its reversal, and both individually balance.
        var entries = journalEntryRepository.findAllByTradeId(captured.getId());
        assertThat(entries).hasSize(2);
        entries.forEach(e -> assertBalanced(e.getId()));
    }

    @Test
    void illegalTransitionIsRejected() {
        TradeMessage message = new TradeMessage(
                "idem-illegal-" + System.nanoTime(), "TRD-ILLEGAL-" + System.nanoTime(),
                "UBS", "AAPL", TradeSide.BUY, new BigDecimal("10"), new BigDecimal("200.00"), "USD", LocalDate.now());
        Trade captured = tradeService.submit(message);

        org.junit.jupiter.api.Assertions.assertThrows(
                com.ledgerline.common.IllegalStateTransitionException.class,
                () -> tradeService.settle(captured.getId())); // NEW -> SETTLED is illegal, must go through AFFIRMED/SETTLING
    }

    private void assertBalanced(Long journalEntryId) {
        var postings = postingRepository.findAllByJournalEntryIdOrderByIdAsc(journalEntryId);
        assertThat(postings).isNotEmpty();
        var debits = postings.stream().filter(p -> p.getDirection() == Direction.DEBIT)
                .map(com.ledgerline.ledger.Posting::getAmount).reduce(BigDecimal.ZERO, BigDecimal::add);
        var credits = postings.stream().filter(p -> p.getDirection() == Direction.CREDIT)
                .map(com.ledgerline.ledger.Posting::getAmount).reduce(BigDecimal.ZERO, BigDecimal::add);
        assertThat(debits).isEqualByComparingTo(credits);
    }

    private LocalDate nextFriday() {
        LocalDate d = LocalDate.now();
        while (d.getDayOfWeek() != java.time.DayOfWeek.FRIDAY) {
            d = d.plusDays(1);
        }
        return d;
    }
}
