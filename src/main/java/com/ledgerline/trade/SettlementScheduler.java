package com.ledgerline.trade;

import java.time.LocalDate;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Drives AFFIRMED trades whose settlement date has arrived through
 * SETTLING -> SETTLED. In production this would run once per business day
 * against the settlement calendar; for the demo it also runs on startup
 * (opt-in) and is exposed as a manual REST trigger
 * ({@code POST /api/v1/settlement/run}) so the demo script can force a run
 * without waiting on the clock.
 */
@Component
public class SettlementScheduler {

    private static final Logger log = LoggerFactory.getLogger(SettlementScheduler.class);

    private final TradeService tradeService;
    private final boolean autoRunOnStartup;

    public SettlementScheduler(TradeService tradeService,
                                @Value("${ledgerline.settlement.auto-run-on-startup:false}") boolean autoRunOnStartup) {
        this.tradeService = tradeService;
        this.autoRunOnStartup = autoRunOnStartup;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void onStartup() {
        if (autoRunOnStartup) {
            runOnce(LocalDate.now());
        }
    }

    @Scheduled(cron = "0 0 1 * * *")
    public void dailyRun() {
        runOnce(LocalDate.now());
    }

    /** Runs the settlement sweep once; returns the number of trades settled. */
    public int runOnce(LocalDate asOf) {
        var due = tradeService.dueForSettlement(asOf);
        int settled = 0;
        for (Trade trade : due) {
            try {
                tradeService.startSettlement(trade.getId());
                tradeService.settle(trade.getId());
                settled++;
            } catch (Exception e) {
                log.error("Settlement sweep failed for trade {}: {}", trade.getId(), e.getMessage(), e);
                tradeService.fail(trade.getId(), "Settlement sweep error: " + e.getMessage());
            }
        }
        if (settled > 0) {
            log.info("Settlement sweep settled {} of {} due trade(s) as of {}", settled, due.size(), asOf);
        }
        return settled;
    }
}
