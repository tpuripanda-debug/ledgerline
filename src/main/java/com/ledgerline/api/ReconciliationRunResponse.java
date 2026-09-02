package com.ledgerline.api;

import com.ledgerline.reconciliation.ReconciliationRun;
import java.time.Instant;
import java.time.LocalDate;

public record ReconciliationRunResponse(
        Long id,
        String counterparty,
        LocalDate statementDate,
        int lineCount,
        int breakCount,
        Instant runAt
) {
    public static ReconciliationRunResponse from(ReconciliationRun r) {
        return new ReconciliationRunResponse(r.getId(), r.getCounterparty(), r.getStatementDate(), r.getLineCount(),
                r.getBreakCount(), r.getRunAt());
    }
}
