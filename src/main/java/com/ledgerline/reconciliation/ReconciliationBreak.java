package com.ledgerline.reconciliation;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import org.hibernate.annotations.CreationTimestamp;

/** One classified difference between the internal book and a counterparty statement line. */
@Entity
@Table(name = "reconciliation_breaks")
public class ReconciliationBreak {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "run_id", nullable = false)
    private Long runId;

    @Column(name = "trade_ref")
    private String tradeRef;

    @Enumerated(EnumType.STRING)
    @Column(name = "break_type", nullable = false)
    private BreakType breakType;

    @Enumerated(EnumType.STRING)
    @Column(name = "severity", nullable = false)
    private BreakSeverity severity;

    @Column(name = "internal_value")
    private String internalValue;

    @Column(name = "external_value")
    private String externalValue;

    @Column(name = "description", nullable = false)
    private String description;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false)
    private BreakStatus status;

    @CreationTimestamp
    @Column(name = "detected_at", nullable = false, updatable = false)
    private Instant detectedAt;

    @Column(name = "resolved_at")
    private Instant resolvedAt;

    protected ReconciliationBreak() {
    }

    public ReconciliationBreak(Long runId, String tradeRef, BreakType breakType, BreakSeverity severity,
                                String internalValue, String externalValue, String description) {
        this.runId = runId;
        this.tradeRef = tradeRef;
        this.breakType = breakType;
        this.severity = severity;
        this.internalValue = internalValue;
        this.externalValue = externalValue;
        this.description = description;
        this.status = BreakStatus.OPEN;
    }

    public void resolve() {
        this.status = BreakStatus.RESOLVED;
        this.resolvedAt = Instant.now();
    }

    public Long getId() {
        return id;
    }

    public Long getRunId() {
        return runId;
    }

    public String getTradeRef() {
        return tradeRef;
    }

    public BreakType getBreakType() {
        return breakType;
    }

    public BreakSeverity getSeverity() {
        return severity;
    }

    public String getInternalValue() {
        return internalValue;
    }

    public String getExternalValue() {
        return externalValue;
    }

    public String getDescription() {
        return description;
    }

    public BreakStatus getStatus() {
        return status;
    }

    public Instant getDetectedAt() {
        return detectedAt;
    }
}
