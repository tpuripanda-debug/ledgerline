package com.ledgerline.ledger;

import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface JournalEntryRepository extends JpaRepository<JournalEntry, Long> {

    List<JournalEntry> findAllByTradeId(Long tradeId);

    @Query("select distinct e from JournalEntry e left join fetch e.postings p left join fetch p.account where e.id = :id")
    Optional<JournalEntry> findByIdWithPostings(@Param("id") Long id);
}
