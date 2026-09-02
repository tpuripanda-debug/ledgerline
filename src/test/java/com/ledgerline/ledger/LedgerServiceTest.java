package com.ledgerline.ledger;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.verifyNoInteractions;

import com.ledgerline.common.UnbalancedEntryException;
import com.ledgerline.ledger.LedgerService.PostingLine;
import java.math.BigDecimal;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class LedgerServiceTest {

    @Mock
    private JournalEntryRepository journalEntryRepository;
    @Mock
    private PostingRepository postingRepository;
    @Mock
    private AccountRepository accountRepository;

    private LedgerService ledgerService;

    @BeforeEach
    void setUp() {
        ledgerService = new LedgerService(journalEntryRepository, postingRepository, accountRepository);
    }

    @Test
    void unbalancedPostingLinesAreRejectedBeforeAnyWrite() {
        Account cash = new Account("FIRM-CASH-USD", AccountType.CASH, "FIRM", "USD");
        Account securities = new Account("FIRM-SECURITIES-USD", AccountType.SECURITIES, "FIRM", "USD");

        List<PostingLine> unbalanced = List.of(
                new PostingLine(cash, Direction.DEBIT, new BigDecimal("100.00"), "USD"),
                new PostingLine(securities, Direction.CREDIT, new BigDecimal("99.00"), "USD"));

        assertThatThrownBy(() -> ledgerService.post(JournalEntryType.TRADE_CAPTURE, 1L, "test", unbalanced))
                .isInstanceOf(UnbalancedEntryException.class)
                .hasMessageContaining("not balanced");

        verifyNoInteractions(journalEntryRepository, postingRepository, accountRepository);
    }

    @Test
    void emptyPostingLinesAreRejected() {
        assertThatThrownBy(() -> ledgerService.post(JournalEntryType.TRADE_CAPTURE, 1L, "test", List.of()))
                .isInstanceOf(UnbalancedEntryException.class);
    }
}
