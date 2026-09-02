package com.ledgerline.trade;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface TradeRepository extends JpaRepository<Trade, Long> {

    Optional<Trade> findByIdempotencyKey(String idempotencyKey);

    Optional<Trade> findByTradeRef(String tradeRef);

    List<Trade> findAllByStatusAndSettlementDateLessThanEqual(TradeStatus status, LocalDate settlementDate);

    List<Trade> findAllByCounterpartyAndStatusIn(String counterparty, List<TradeStatus> statuses);

    List<Trade> findAllByStatus(TradeStatus status);
}
