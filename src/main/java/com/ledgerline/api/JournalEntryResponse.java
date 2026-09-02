package com.ledgerline.api;

import com.ledgerline.ledger.JournalEntry;
import java.time.Instant;
import java.util.List;

public record JournalEntryResponse(
        Long id,
        String entryType,
        Long tradeId,
        String description,
        Instant postedAt,
        List<PostingResponse> postings
) {
    public static JournalEntryResponse from(JournalEntry e) {
        return new JournalEntryResponse(e.getId(), e.getEntryType().name(), e.getTradeId(), e.getDescription(),
                e.getPostedAt(), e.getPostings().stream().map(PostingResponse::from).toList());
    }
}
