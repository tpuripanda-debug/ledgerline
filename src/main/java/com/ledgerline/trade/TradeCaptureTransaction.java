package com.ledgerline.trade;

import com.ledgerline.calendar.BusinessCalendar;
import com.ledgerline.ledger.Account;
import com.ledgerline.ledger.AccountService;
import com.ledgerline.ledger.Direction;
import com.ledgerline.ledger.JournalEntry;
import com.ledgerline.ledger.JournalEntryType;
import com.ledgerline.ledger.LedgerService;
import com.ledgerline.ledger.LedgerService.PostingLine;
import com.ledgerline.outbox.OutboxService;
import com.ledgerline.outbox.TradeEventPayload;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * The single-attempt "insert this trade and book its capture postings"
 * transaction, isolated in its own {@link Propagation#REQUIRES_NEW}
 * transaction on purpose.
 *
 * <p>Why isolated: on a unique-constraint violation (two threads racing to
 * insert the same idempotency key), Postgres marks the whole transaction
 * aborted — every subsequent statement on that connection fails with
 * "current transaction is aborted" until rollback. If the insert attempt
 * shared a transaction with the caller's read-after-loss query, that
 * read would also fail. Running the attempt in its own transaction means
 * a lost race cleanly rolls back only this transaction; the caller
 * ({@link TradeService#submit}) then issues its "who won" read in a fresh
 * transaction on a healthy connection.
 */
@Service
class TradeCaptureTransaction {

    private static final Logger log = LoggerFactory.getLogger(TradeCaptureTransaction.class);
    private static final String TOPIC = "ledgerline.trade-events";

    private final TradeRepository tradeRepository;
    private final LedgerService ledgerService;
    private final AccountService accountService;
    private final BusinessCalendar businessCalendar;
    private final OutboxService outboxService;

    TradeCaptureTransaction(TradeRepository tradeRepository, LedgerService ledgerService, AccountService accountService,
                             BusinessCalendar businessCalendar, OutboxService outboxService) {
        this.tradeRepository = tradeRepository;
        this.ledgerService = ledgerService;
        this.accountService = accountService;
        this.businessCalendar = businessCalendar;
        this.outboxService = outboxService;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    Trade attemptCapture(TradeMessage message) {
        var settlementDate = businessCalendar.settlementDateFor(message.tradeDate());
        Trade trade = new Trade(
                message.tradeRef(), message.idempotencyKey(), message.counterparty(), message.instrument(),
                message.side(), message.quantity(), message.price(), message.currency(),
                message.tradeDate(), settlementDate);
        // Flush immediately so a unique-constraint violation (duplicate
        // idempotency_key or trade_ref) surfaces here, before any ledger
        // postings are attempted.
        trade = tradeRepository.saveAndFlush(trade);

        JournalEntry capture = bookCapture(trade);
        trade.setCaptureJournalEntryId(capture.getId());

        publishEvent(trade, "TRADE_CAPTURED");
        log.info("Captured trade {} ref={} settlementDate={}", trade.getId(), trade.getTradeRef(), settlementDate);
        return trade;
    }

    private JournalEntry bookCapture(Trade trade) {
        Account firmSecurities = accountService.firmSecurities(trade.getCurrency());
        Account receivable = accountService.counterpartyReceivable(trade.getCounterparty(), trade.getCurrency());
        Account payable = accountService.counterpartyPayable(trade.getCounterparty(), trade.getCurrency());

        List<PostingLine> lines = trade.getSide() == TradeSide.BUY
                ? List.of(
                        new PostingLine(firmSecurities, Direction.DEBIT, trade.notional(), trade.getCurrency()),
                        new PostingLine(payable, Direction.CREDIT, trade.notional(), trade.getCurrency()))
                : List.of(
                        new PostingLine(receivable, Direction.DEBIT, trade.notional(), trade.getCurrency()),
                        new PostingLine(firmSecurities, Direction.CREDIT, trade.notional(), trade.getCurrency()));

        return ledgerService.post(JournalEntryType.TRADE_CAPTURE, trade.getId(),
                "Trade capture " + trade.getTradeRef(), lines);
    }

    private void publishEvent(Trade trade, String eventType) {
        TradeEventPayload payload = new TradeEventPayload(
                UUID.randomUUID(), eventType, trade.getId(), trade.getTradeRef(), trade.getCounterparty(),
                trade.getInstrument(), trade.getSide().name(), trade.getQuantity(), trade.getPrice(),
                trade.getStatus().name(), trade.getSettlementDate());
        outboxService.write(payload.eventId(), "TRADE", trade.getTradeRef(), eventType, TOPIC, payload);
    }
}
