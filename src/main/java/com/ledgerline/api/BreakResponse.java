package com.ledgerline.api;

import com.ledgerline.reconciliation.ReconciliationBreak;
import java.time.Instant;

public record BreakResponse(
        Long id,
        Long runId,
        String tradeRef,
        String breakType,
        String severity,
        String internalValue,
        String externalValue,
        String description,
        String status,
        Instant detectedAt
) {
    public static BreakResponse from(ReconciliationBreak b) {
        return new BreakResponse(b.getId(), b.getRunId(), b.getTradeRef(), b.getBreakType().name(),
                b.getSeverity().name(), b.getInternalValue(), b.getExternalValue(), b.getDescription(),
                b.getStatus().name(), b.getDetectedAt());
    }
}
