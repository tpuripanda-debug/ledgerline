package com.ledgerline.ledger;

import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface PostingRepository extends JpaRepository<Posting, Long> {

    List<Posting> findAllByJournalEntryIdOrderByIdAsc(Long journalEntryId);

    List<Posting> findAllByAccountIdOrderByIdDesc(Long accountId);
}
