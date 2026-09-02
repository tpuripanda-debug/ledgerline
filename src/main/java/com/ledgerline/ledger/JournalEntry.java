package com.ledgerline.ledger;

import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.OneToMany;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.hibernate.annotations.CreationTimestamp;

/**
 * A balanced group of postings representing one economic event. The
 * database enforces balance with a deferred constraint trigger
 * (see V1__init_accounts_and_ledger.sql); {@link com.ledgerline.ledger.LedgerService}
 * enforces it again in Java before it ever reaches the DB, so a bug in the
 * service is caught in-process rather than as a 500 on commit.
 */
@Entity
@Table(name = "journal_entries")
public class JournalEntry {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Enumerated(EnumType.STRING)
    @Column(name = "entry_type", nullable = false)
    private JournalEntryType entryType;

    @Column(name = "trade_id")
    private Long tradeId;

    @Column(name = "description")
    private String description;

    @Column(name = "posted_at", nullable = false)
    private Instant postedAt;

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @OneToMany(mappedBy = "journalEntry", cascade = CascadeType.ALL)
    private List<Posting> postings = new ArrayList<>();

    protected JournalEntry() {
    }

    public JournalEntry(JournalEntryType entryType, Long tradeId, String description) {
        this.entryType = entryType;
        this.tradeId = tradeId;
        this.description = description;
        this.postedAt = Instant.now();
    }

    public Long getId() {
        return id;
    }

    public JournalEntryType getEntryType() {
        return entryType;
    }

    public Long getTradeId() {
        return tradeId;
    }

    public String getDescription() {
        return description;
    }

    public Instant getPostedAt() {
        return postedAt;
    }

    public List<Posting> getPostings() {
        return postings;
    }
}
