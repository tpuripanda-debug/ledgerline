package com.ledgerline.reconciliation;

import com.ledgerline.trade.Trade;
import com.ledgerline.trade.TradeRepository;
import com.ledgerline.trade.TradeStatus;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Diffs the internal book against an ingested counterparty statement and
 * classifies every difference by cause.
 *
 * <p>Classification order (first match wins — a trade that differs on both
 * quantity and price is still reported once, as QUANTITY, since a
 * quantity break usually explains any accompanying price drift on notional
 * cross-checks):
 * <ol>
 *   <li><b>MISSING_LEG</b> — a trade_ref exists on only one side.</li>
 *   <li><b>QUANTITY</b> — matched, quantity differs.</li>
 *   <li><b>PRICE</b> — matched, quantity ties, price differs beyond tolerance.</li>
 *   <li><b>TIMING</b> — matched, quantity and price tie, settlement date differs.</li>
 *   <li><b>UNMATCHED</b> — matched by ref but the instrument/side don't
 *       agree at all, so none of the field-level classifications apply
 *       cleanly (a "we don't trust this match" catch-all).</li>
 * </ol>
 */
@Service
public class ReconciliationService {

    private static final Logger log = LoggerFactory.getLogger(ReconciliationService.class);
    private static final BigDecimal PRICE_TOLERANCE = new BigDecimal("0.01");
    private static final BigDecimal QUANTITY_TOLERANCE = new BigDecimal("0.000001");

    private final TradeRepository tradeRepository;
    private final ReconciliationRunRepository runRepository;
    private final ReconciliationBreakRepository breakRepository;

    public ReconciliationService(TradeRepository tradeRepository, ReconciliationRunRepository runRepository,
                                  ReconciliationBreakRepository breakRepository) {
        this.tradeRepository = tradeRepository;
        this.runRepository = runRepository;
        this.breakRepository = breakRepository;
    }

    @Transactional
    public ReconciliationRun reconcile(String counterparty, LocalDate statementDate, List<StatementLine> statementLines) {
        List<Trade> internalTrades = tradeRepository.findAllByCounterpartyAndStatusIn(
                counterparty, List.of(TradeStatus.AFFIRMED, TradeStatus.SETTLING, TradeStatus.SETTLED));

        Map<String, Trade> internalByRef = new HashMap<>();
        for (Trade t : internalTrades) {
            internalByRef.put(t.getTradeRef(), t);
        }
        Map<String, StatementLine> externalByRef = new HashMap<>();
        for (StatementLine l : statementLines) {
            externalByRef.put(l.tradeRef(), l);
        }

        ReconciliationRun run = runRepository.save(new ReconciliationRun(counterparty, statementDate, statementLines.size(), 0));

        int breaks = 0;
        for (String ref : union(internalByRef.keySet(), externalByRef.keySet())) {
            Trade internal = internalByRef.get(ref);
            StatementLine external = externalByRef.get(ref);

            ReconciliationBreak b = classify(run.getId(), ref, internal, external);
            if (b != null) {
                breakRepository.save(b);
                breaks++;
            }
        }

        run.updateTally(statementLines.size(), breaks);
        log.info("Reconciliation run {} for {} on {}: {} lines, {} breaks",
                run.getId(), counterparty, statementDate, statementLines.size(), breaks);
        return run;
    }

    private ReconciliationBreak classify(Long runId, String ref, Trade internal, StatementLine external) {
        if (internal == null) {
            return new ReconciliationBreak(runId, ref, BreakType.MISSING_LEG, BreakSeverity.HIGH,
                    "none", describe(external),
                    "Counterparty statement has trade " + ref + " with no matching internal trade");
        }
        if (external == null) {
            return new ReconciliationBreak(runId, ref, BreakType.MISSING_LEG, BreakSeverity.HIGH,
                    describe(internal), "none",
                    "Internal book has trade " + ref + " with no matching counterparty statement line");
        }

        boolean instrumentMatches = internal.getInstrument().equalsIgnoreCase(external.instrument());
        boolean sideMatches = internal.getSide().name().equalsIgnoreCase(external.side());
        if (!instrumentMatches || !sideMatches) {
            return new ReconciliationBreak(runId, ref, BreakType.UNMATCHED, BreakSeverity.MEDIUM,
                    describe(internal), describe(external),
                    "Trade " + ref + " matched by ref but instrument/side disagree");
        }

        boolean quantityMatches = internal.getQuantity().subtract(external.quantity()).abs().compareTo(QUANTITY_TOLERANCE) <= 0;
        if (!quantityMatches) {
            BigDecimal diff = internal.getQuantity().subtract(external.quantity()).abs();
            BreakSeverity severity = diff.compareTo(internal.getQuantity().multiply(new BigDecimal("0.1"))) > 0
                    ? BreakSeverity.HIGH : BreakSeverity.MEDIUM;
            return new ReconciliationBreak(runId, ref, BreakType.QUANTITY, severity,
                    describe(internal), describe(external),
                    "Trade " + ref + " quantity mismatch: internal=" + internal.getQuantity() + " external=" + external.quantity());
        }

        boolean priceMatches = internal.getPrice().subtract(external.price()).abs().compareTo(PRICE_TOLERANCE) <= 0;
        if (!priceMatches) {
            BigDecimal diffBps = internal.getPrice().subtract(external.price()).abs()
                    .divide(internal.getPrice(), 6, java.math.RoundingMode.HALF_UP);
            BreakSeverity severity = diffBps.compareTo(new BigDecimal("0.01")) > 0 ? BreakSeverity.HIGH : BreakSeverity.LOW;
            return new ReconciliationBreak(runId, ref, BreakType.PRICE, severity,
                    describe(internal), describe(external),
                    "Trade " + ref + " price mismatch: internal=" + internal.getPrice() + " external=" + external.price());
        }

        if (!internal.getSettlementDate().equals(external.settlementDate())) {
            return new ReconciliationBreak(runId, ref, BreakType.TIMING, BreakSeverity.LOW,
                    describe(internal), describe(external),
                    "Trade " + ref + " settlement date mismatch: internal=" + internal.getSettlementDate()
                            + " external=" + external.settlementDate());
        }

        return null; // matched cleanly, no break
    }

    private String describe(Trade t) {
        return "%s %s %s@%s settle=%s".formatted(t.getSide(), t.getQuantity(), t.getInstrument(), t.getPrice(), t.getSettlementDate());
    }

    private String describe(StatementLine l) {
        return "%s %s %s@%s settle=%s".formatted(l.side(), l.quantity(), l.instrument(), l.price(), l.settlementDate());
    }

    private java.util.Set<String> union(java.util.Set<String> a, java.util.Set<String> b) {
        java.util.Set<String> result = new java.util.LinkedHashSet<>(a);
        result.addAll(b);
        return result;
    }
}
