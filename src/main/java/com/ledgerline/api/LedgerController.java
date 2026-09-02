package com.ledgerline.api;

import com.ledgerline.common.NotFoundException;
import com.ledgerline.ledger.AccountRepository;
import com.ledgerline.ledger.JournalEntryRepository;
import com.ledgerline.ledger.PostingRepository;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1")
@Tag(name = "Ledger", description = "Chart of accounts, balances and journal entries")
public class LedgerController {

    private final AccountRepository accountRepository;
    private final JournalEntryRepository journalEntryRepository;
    private final PostingRepository postingRepository;

    public LedgerController(AccountRepository accountRepository, JournalEntryRepository journalEntryRepository,
                             PostingRepository postingRepository) {
        this.accountRepository = accountRepository;
        this.journalEntryRepository = journalEntryRepository;
        this.postingRepository = postingRepository;
    }

    @GetMapping("/accounts")
    public List<AccountResponse> listAccounts() {
        return accountRepository.findAll().stream().map(AccountResponse::from).toList();
    }

    @GetMapping("/accounts/{id}")
    public AccountResponse getAccount(@PathVariable Long id) {
        return accountRepository.findById(id).map(AccountResponse::from)
                .orElseThrow(() -> new NotFoundException("Account not found: " + id));
    }

    @GetMapping("/accounts/{id}/postings")
    public List<PostingResponse> accountPostings(@PathVariable Long id) {
        return postingRepository.findAllByAccountIdOrderByIdDesc(id).stream().map(PostingResponse::from).toList();
    }

    @GetMapping("/journal-entries/{id}")
    public JournalEntryResponse getJournalEntry(@PathVariable Long id) {
        return journalEntryRepository.findByIdWithPostings(id).map(JournalEntryResponse::from)
                .orElseThrow(() -> new NotFoundException("Journal entry not found: " + id));
    }
}
