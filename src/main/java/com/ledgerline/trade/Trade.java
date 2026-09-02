package com.ledgerline.trade;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.UpdateTimestamp;

/**
 * A trade moving through NEW -> AFFIRMED -> SETTLING -> SETTLED (or aborting
 * to FAILED/CANCELLED). {@link #version} is the optimistic-lock column
 * guarding concurrent lifecycle transitions on the same trade; {@link
 * #idempotencyKey} is the unique key that makes replaying the same inbound
 * trade message a safe no-op (see {@link TradeService#submit}).
 */
@Entity
@Table(name = "trades")
public class Trade {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "trade_ref", nullable = false, unique = true)
    private String tradeRef;

    @Column(name = "idempotency_key", nullable = false, unique = true)
    private String idempotencyKey;

    @Column(name = "counterparty", nullable = false)
    private String counterparty;

    @Column(name = "instrument", nullable = false)
    private String instrument;

    @Enumerated(EnumType.STRING)
    @Column(name = "side", nullable = false)
    private TradeSide side;

    @Column(name = "quantity", nullable = false, precision = 20, scale = 6)
    private BigDecimal quantity;

    @Column(name = "price", nullable = false, precision = 20, scale = 6)
    private BigDecimal price;

    @Column(name = "currency", nullable = false)
    private String currency;

    @Column(name = "trade_date", nullable = false)
    private LocalDate tradeDate;

    @Column(name = "settlement_date", nullable = false)
    private LocalDate settlementDate;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false)
    private TradeStatus status;

    @Column(name = "capture_journal_entry_id")
    private Long captureJournalEntryId;

    @Column(name = "settlement_journal_entry_id")
    private Long settlementJournalEntryId;

    @Column(name = "failure_reason")
    private String failureReason;

    @Version
    @Column(name = "version", nullable = false)
    private Long version;

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @UpdateTimestamp
    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected Trade() {
    }

    public Trade(String tradeRef, String idempotencyKey, String counterparty, String instrument, TradeSide side,
                 BigDecimal quantity, BigDecimal price, String currency, LocalDate tradeDate, LocalDate settlementDate) {
        this.tradeRef = tradeRef;
        this.idempotencyKey = idempotencyKey;
        this.counterparty = counterparty;
        this.instrument = instrument;
        this.side = side;
        this.quantity = quantity;
        this.price = price;
        this.currency = currency;
        this.tradeDate = tradeDate;
        this.settlementDate = settlementDate;
        this.status = TradeStatus.NEW;
    }

    public BigDecimal notional() {
        return quantity.multiply(price);
    }

    public void transitionTo(TradeStatus target) {
        this.status = target;
    }

    public void markFailed(String reason) {
        this.status = TradeStatus.FAILED;
        this.failureReason = reason;
    }

    public Long getId() {
        return id;
    }

    public String getTradeRef() {
        return tradeRef;
    }

    public String getIdempotencyKey() {
        return idempotencyKey;
    }

    public String getCounterparty() {
        return counterparty;
    }

    public String getInstrument() {
        return instrument;
    }

    public TradeSide getSide() {
        return side;
    }

    public BigDecimal getQuantity() {
        return quantity;
    }

    public BigDecimal getPrice() {
        return price;
    }

    public String getCurrency() {
        return currency;
    }

    public LocalDate getTradeDate() {
        return tradeDate;
    }

    public LocalDate getSettlementDate() {
        return settlementDate;
    }

    public TradeStatus getStatus() {
        return status;
    }

    public Long getCaptureJournalEntryId() {
        return captureJournalEntryId;
    }

    public void setCaptureJournalEntryId(Long captureJournalEntryId) {
        this.captureJournalEntryId = captureJournalEntryId;
    }

    public Long getSettlementJournalEntryId() {
        return settlementJournalEntryId;
    }

    public void setSettlementJournalEntryId(Long settlementJournalEntryId) {
        this.settlementJournalEntryId = settlementJournalEntryId;
    }

    public String getFailureReason() {
        return failureReason;
    }

    public Long getVersion() {
        return version;
    }
}
