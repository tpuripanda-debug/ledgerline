package com.ledgerline.reconciliation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.ledgerline.trade.Trade;
import com.ledgerline.trade.TradeRepository;
import com.ledgerline.trade.TradeSide;
import com.ledgerline.trade.TradeStatus;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class ReconciliationServiceTest {

    @Mock
    private TradeRepository tradeRepository;
    @Mock
    private ReconciliationRunRepository runRepository;
    @Mock
    private ReconciliationBreakRepository breakRepository;

    private ReconciliationService service;

    private static final String CPTY = "GOLDMAN-PRIME";
    private static final LocalDate SETTLE = LocalDate.of(2026, 9, 3);

    @BeforeEach
    void setUp() {
        service = new ReconciliationService(tradeRepository, runRepository, breakRepository);
        when(runRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));
    }

    private Trade internalTrade(String ref, TradeSide side, String qty, String price, LocalDate settle) {
        return new Trade(ref, "idem-" + ref, CPTY, "AAPL", side, new BigDecimal(qty), new BigDecimal(price), "USD",
                settle.minusDays(1), settle);
    }

    @Test
    void matchedTradeProducesNoBreak() {
        Trade t = internalTrade("T1", TradeSide.BUY, "100", "150.00", SETTLE);
        when(tradeRepository.findAllByCounterpartyAndStatusIn(CPTY, List.of(TradeStatus.AFFIRMED, TradeStatus.SETTLING, TradeStatus.SETTLED)))
                .thenReturn(List.of(t));

        StatementLine matching = new StatementLine("T1", "AAPL", "BUY", new BigDecimal("100"), new BigDecimal("150.00"), SETTLE);
        service.reconcile(CPTY, SETTLE, List.of(matching));

        verify(breakRepository, org.mockito.Mockito.never()).save(any());
    }

    @Test
    void internalTradeMissingFromStatementIsMissingLeg() {
        Trade t = internalTrade("T2", TradeSide.SELL, "50", "99.50", SETTLE);
        when(tradeRepository.findAllByCounterpartyAndStatusIn(CPTY, List.of(TradeStatus.AFFIRMED, TradeStatus.SETTLING, TradeStatus.SETTLED)))
                .thenReturn(List.of(t));

        service.reconcile(CPTY, SETTLE, List.of());

        ArgumentCaptor<ReconciliationBreak> captor = ArgumentCaptor.forClass(ReconciliationBreak.class);
        verify(breakRepository).save(captor.capture());
        assertThat(captor.getValue().getBreakType()).isEqualTo(BreakType.MISSING_LEG);
        assertThat(captor.getValue().getSeverity()).isEqualTo(BreakSeverity.HIGH);
    }

    @Test
    void statementLineMissingFromInternalIsMissingLeg() {
        when(tradeRepository.findAllByCounterpartyAndStatusIn(any(), any())).thenReturn(List.of());
        StatementLine orphan = new StatementLine("T3", "MSFT", "BUY", new BigDecimal("10"), new BigDecimal("300"), SETTLE);

        service.reconcile(CPTY, SETTLE, List.of(orphan));

        ArgumentCaptor<ReconciliationBreak> captor = ArgumentCaptor.forClass(ReconciliationBreak.class);
        verify(breakRepository).save(captor.capture());
        assertThat(captor.getValue().getBreakType()).isEqualTo(BreakType.MISSING_LEG);
    }

    @Test
    void quantityMismatchIsClassifiedAsQuantityBreak() {
        Trade t = internalTrade("T4", TradeSide.BUY, "100", "10.00", SETTLE);
        when(tradeRepository.findAllByCounterpartyAndStatusIn(any(), any())).thenReturn(List.of(t));

        StatementLine mismatch = new StatementLine("T4", "AAPL", "BUY", new BigDecimal("90"), new BigDecimal("10.00"), SETTLE);
        service.reconcile(CPTY, SETTLE, List.of(mismatch));

        ArgumentCaptor<ReconciliationBreak> captor = ArgumentCaptor.forClass(ReconciliationBreak.class);
        verify(breakRepository).save(captor.capture());
        assertThat(captor.getValue().getBreakType()).isEqualTo(BreakType.QUANTITY);
    }

    @Test
    void priceMismatchIsClassifiedAsPriceBreak() {
        Trade t = internalTrade("T5", TradeSide.BUY, "100", "10.00", SETTLE);
        when(tradeRepository.findAllByCounterpartyAndStatusIn(any(), any())).thenReturn(List.of(t));

        StatementLine mismatch = new StatementLine("T5", "AAPL", "BUY", new BigDecimal("100"), new BigDecimal("10.50"), SETTLE);
        service.reconcile(CPTY, SETTLE, List.of(mismatch));

        ArgumentCaptor<ReconciliationBreak> captor = ArgumentCaptor.forClass(ReconciliationBreak.class);
        verify(breakRepository).save(captor.capture());
        assertThat(captor.getValue().getBreakType()).isEqualTo(BreakType.PRICE);
    }

    @Test
    void settlementDateMismatchIsClassifiedAsTimingBreak() {
        Trade t = internalTrade("T6", TradeSide.BUY, "100", "10.00", SETTLE);
        when(tradeRepository.findAllByCounterpartyAndStatusIn(any(), any())).thenReturn(List.of(t));

        StatementLine mismatch = new StatementLine("T6", "AAPL", "BUY", new BigDecimal("100"), new BigDecimal("10.00"), SETTLE.plusDays(1));
        service.reconcile(CPTY, SETTLE, List.of(mismatch));

        ArgumentCaptor<ReconciliationBreak> captor = ArgumentCaptor.forClass(ReconciliationBreak.class);
        verify(breakRepository).save(captor.capture());
        assertThat(captor.getValue().getBreakType()).isEqualTo(BreakType.TIMING);
    }

    @Test
    void sideMismatchIsClassifiedAsUnmatched() {
        Trade t = internalTrade("T7", TradeSide.BUY, "100", "10.00", SETTLE);
        when(tradeRepository.findAllByCounterpartyAndStatusIn(any(), any())).thenReturn(List.of(t));

        StatementLine mismatch = new StatementLine("T7", "AAPL", "SELL", new BigDecimal("100"), new BigDecimal("10.00"), SETTLE);
        service.reconcile(CPTY, SETTLE, List.of(mismatch));

        ArgumentCaptor<ReconciliationBreak> captor = ArgumentCaptor.forClass(ReconciliationBreak.class);
        verify(breakRepository).save(captor.capture());
        assertThat(captor.getValue().getBreakType()).isEqualTo(BreakType.UNMATCHED);
    }
}
