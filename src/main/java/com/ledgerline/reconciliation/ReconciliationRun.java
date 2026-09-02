package com.ledgerline.reconciliation;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.time.LocalDate;
import org.hibernate.annotations.CreationTimestamp;

@Entity
@Table(name = "reconciliation_runs")
public class ReconciliationRun {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "counterparty", nullable = false)
    private String counterparty;

    @Column(name = "statement_date", nullable = false)
    private LocalDate statementDate;

    @Column(name = "line_count", nullable = false)
    private int lineCount;

    @Column(name = "break_count", nullable = false)
    private int breakCount;

    @CreationTimestamp
    @Column(name = "run_at", nullable = false, updatable = false)
    private Instant runAt;

    protected ReconciliationRun() {
    }

    public ReconciliationRun(String counterparty, LocalDate statementDate, int lineCount, int breakCount) {
        this.counterparty = counterparty;
        this.statementDate = statementDate;
        this.lineCount = lineCount;
        this.breakCount = breakCount;
    }

    public void updateTally(int lineCount, int breakCount) {
        this.lineCount = lineCount;
        this.breakCount = breakCount;
    }

    public Long getId() {
        return id;
    }

    public String getCounterparty() {
        return counterparty;
    }

    public LocalDate getStatementDate() {
        return statementDate;
    }

    public int getLineCount() {
        return lineCount;
    }

    public int getBreakCount() {
        return breakCount;
    }

    public Instant getRunAt() {
        return runAt;
    }
}
