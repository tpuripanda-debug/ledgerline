package com.ledgerline.reconciliation;

import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ReconciliationBreakRepository extends JpaRepository<ReconciliationBreak, Long> {

    List<ReconciliationBreak> findAllByStatus(BreakStatus status);

    List<ReconciliationBreak> findAllByBreakType(BreakType breakType);

    List<ReconciliationBreak> findAllByStatusAndBreakType(BreakStatus status, BreakType breakType);
}
