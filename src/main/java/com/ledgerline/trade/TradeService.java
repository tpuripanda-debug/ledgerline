package com.ledgerline.trade;

import com.ledgerline.common.NotFoundException;
import com.ledgerline.ledger.Account;
import com.ledgerline.ledger.AccountService;
import com.ledgerline.ledger.Direction;
import com.ledgerline.ledger.JournalEntry;
import com.ledgerline.ledger.JournalEntryRepository;
import com.ledgerline.ledger.JournalEntryType;
import com.ledgerline.ledger.LedgerService;
import com.ledgerline.ledger.LedgerService.PostingLine;
import com.ledgerline.outbox.OutboxService;
import com.ledgerline.outbox.TradeEventPayload;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Orchestrates the trade lifecycle: idempotent capture, affirmation,
 * settlement start, final settlement, and cancel/fail with reversal.
 *
 * <p><b>Idempotency:</b> {@link #submit} is keyed on {@code idempotencyKey},
 * which carries a unique DB constraint (see {@code trades.idempotency_key}
 * in V2 migration). Replaying the exact same inbound message — same
 * key — is guaranteed to book postings at most once: the happy path checks
 * for an existing row first; the race-losing path (a concurrent duplicate
 * insert attempt in {@link TradeCaptureTransaction}) catches the unique
 * constraint violation and returns the winner's row instead of erroring.
 * The insert-and-book-postings step runs in its own transaction (see
 * {@link TradeCaptureTransaction} for why) so a lost race never poisons
 * this method's own transactional state.
 */
@Service
public class TradeService {

    private static final Logger log = LoggerFactory.getLogger(TradeService.class);
    private static final String TOPIC = "ledgerline.trade-events";

    private final TradeRepository tradeRepository;
    private final LedgerService ledgerService;
    private final AccountService accountService;
    private final OutboxService outboxService;
    private final JournalEntryRepository journalEntryRepository;
    private final TradeCaptureTransaction tradeCaptureTransaction;

    public TradeService(TradeRepository tradeRepository, LedgerService ledgerService, AccountService accountService,
                         OutboxService outboxService, JournalEntryRepository journalEntryRepository,
                         TradeCaptureTransaction tradeCaptureTransaction) {
        this.tradeRepository = tradeRepository;
        this.ledgerService = ledgerService;
        this.accountService = accountService;
        this.outboxService = outboxService;
        this.journalEntryRepository = journalEntryRepository;
        this.tradeCaptureTransaction = tradeCaptureTransaction;
    }

    /**
     * Not itself transactional: the happy-path read, the isolated capture
     * attempt, and the lost-race read are each their own transaction on
     * purpose (see {@link TradeCaptureTransaction}).
     */
    public Trade submit(TradeMessage message) {
        var existing = tradeRepository.findByIdempotencyKey(message.idempotencyKey());
        if (existing.isPresent()) {
            log.info("Idempotent replay of trade message key={} -> trade {} (no-op)",
                    message.idempotencyKey(), existing.get().getId());
            return existing.get();
        }

        try {
            return tradeCaptureTransaction.attemptCapture(message);
        } catch (DataIntegrityViolationException raceLost) {
            // Another thread/instance won the race to insert this idempotency
            // key (or trade ref) first; the capture transaction rolled back
            // cleanly on its own connection, so this fresh read (its own
            // transaction) just hands back the winner's row.
            Trade winner = tradeRepository.findByIdempotencyKey(message.idempotencyKey())
                    .orElseThrow(() -> raceLost);
            log.info("Lost idempotency race for key={}, returning existing trade {}",
                    message.idempotencyKey(), winner.getId());
            return winner;
        }
    }

    @Transactional
    public Trade affirm(Long tradeId) {
        Trade trade = get(tradeId);
        TradeStateMachine.assertLegal(trade.getStatus(), TradeStatus.AFFIRMED);
        trade.transitionTo(TradeStatus.AFFIRMED);
        publishEvent(trade, "TRADE_AFFIRMED");
        return trade;
    }

    @Transactional
    public Trade startSettlement(Long tradeId) {
        Trade trade = get(tradeId);
        TradeStateMachine.assertLegal(trade.getStatus(), TradeStatus.SETTLING);
        trade.transitionTo(TradeStatus.SETTLING);
        publishEvent(trade, "TRADE_SETTLING");
        return trade;
    }

    @Transactional
    public Trade settle(Long tradeId) {
        Trade trade = get(tradeId);
        TradeStateMachine.assertLegal(trade.getStatus(), TradeStatus.SETTLED);

        JournalEntry settlement = bookSettlement(trade);
        trade.setSettlementJournalEntryId(settlement.getId());
        trade.transitionTo(TradeStatus.SETTLED);

        publishEvent(trade, "TRADE_SETTLED");
        log.info("Settled trade {} ref={}", trade.getId(), trade.getTradeRef());
        return trade;
    }

    private JournalEntry bookSettlement(Trade trade) {
        Account firmCash = accountService.firmCash(trade.getCurrency());
        Account receivable = accountService.counterpartyReceivable(trade.getCounterparty(), trade.getCurrency());
        Account payable = accountService.counterpartyPayable(trade.getCounterparty(), trade.getCurrency());

        List<PostingLine> lines = trade.getSide() == TradeSide.BUY
                ? List.of(
                        new PostingLine(payable, Direction.DEBIT, trade.notional(), trade.getCurrency()),
                        new PostingLine(firmCash, Direction.CREDIT, trade.notional(), trade.getCurrency()))
                : List.of(
                        new PostingLine(firmCash, Direction.DEBIT, trade.notional(), trade.getCurrency()),
                        new PostingLine(receivable, Direction.CREDIT, trade.notional(), trade.getCurrency()));

        return ledgerService.post(JournalEntryType.SETTLEMENT, trade.getId(),
                "Settlement " + trade.getTradeRef(), lines);
    }

    @Transactional
    public Trade cancel(Long tradeId, String reason) {
        Trade trade = get(tradeId);
        TradeStateMachine.assertLegal(trade.getStatus(), TradeStatus.CANCELLED);
        reverseCaptureIfPresent(trade, "Cancellation of " + trade.getTradeRef() + ": " + reason);
        trade.transitionTo(TradeStatus.CANCELLED);
        publishEvent(trade, "TRADE_CANCELLED");
        return trade;
    }

    @Transactional
    public Trade fail(Long tradeId, String reason) {
        Trade trade = get(tradeId);
        TradeStateMachine.assertLegal(trade.getStatus(), TradeStatus.FAILED);
        reverseCaptureIfPresent(trade, "Failure of " + trade.getTradeRef() + ": " + reason);
        trade.markFailed(reason);
        publishEvent(trade, "TRADE_FAILED");
        return trade;
    }

    private void reverseCaptureIfPresent(Trade trade, String description) {
        if (trade.getCaptureJournalEntryId() == null) {
            return;
        }
        JournalEntry capture = journalEntryRepository.findById(trade.getCaptureJournalEntryId())
                .orElseThrow(() -> new IllegalStateException(
                        "Trade " + trade.getId() + " references missing capture entry " + trade.getCaptureJournalEntryId()));
        ledgerService.reverse(capture, description);
    }

    @Transactional(readOnly = true)
    public Trade get(Long tradeId) {
        return tradeRepository.findById(tradeId)
                .orElseThrow(() -> new NotFoundException("Trade not found: " + tradeId));
    }

    @Transactional(readOnly = true)
    public List<Trade> dueForSettlement(java.time.LocalDate asOf) {
        return tradeRepository.findAllByStatusAndSettlementDateLessThanEqual(TradeStatus.AFFIRMED, asOf);
    }

    private void publishEvent(Trade trade, String eventType) {
        TradeEventPayload payload = new TradeEventPayload(
                UUID.randomUUID(), eventType, trade.getId(), trade.getTradeRef(), trade.getCounterparty(),
                trade.getInstrument(), trade.getSide().name(), trade.getQuantity(), trade.getPrice(),
                trade.getStatus().name(), trade.getSettlementDate());
        outboxService.write(payload.eventId(), "TRADE", trade.getTradeRef(), eventType, TOPIC, payload);
    }
}
