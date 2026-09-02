package com.ledgerline.ledger;

import com.ledgerline.common.UnbalancedEntryException;
import java.math.BigDecimal;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.retry.annotation.Backoff;
import org.springframework.retry.annotation.Retryable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The double-entry posting engine. Every call to {@link #post} either
 * writes a fully balanced set of postings and updates every account's
 * running balance, or writes nothing.
 *
 * <p>Balance is enforced twice: here in Java (fail fast, no round trip)
 * and again by the deferred DB constraint trigger on {@code postings}
 * (belt and suspenders — catches any future code path that bypasses this
 * service). Account balance updates go through JPA's {@code @Version}
 * optimistic lock; {@link #post} is {@code @Retryable} so a transient
 * lock conflict between two trades hitting the same shared account (e.g.
 * the firm cash account) is retried automatically rather than surfaced
 * to the caller.
 */
@Service
public class LedgerService {

    private static final Logger log = LoggerFactory.getLogger(LedgerService.class);
    private static final BigDecimal EPSILON = new BigDecimal("0.000001");

    private final JournalEntryRepository journalEntryRepository;
    private final PostingRepository postingRepository;
    private final AccountRepository accountRepository;

    public LedgerService(JournalEntryRepository journalEntryRepository,
                          PostingRepository postingRepository,
                          AccountRepository accountRepository) {
        this.journalEntryRepository = journalEntryRepository;
        this.postingRepository = postingRepository;
        this.accountRepository = accountRepository;
    }

    /**
     * Books a balanced journal entry. {@code lines} must contain at least
     * one debit and one credit whose amounts sum equal; every account
     * touched gets its balance updated in the same transaction under
     * optimistic locking.
     */
    @Retryable(
            retryFor = ObjectOptimisticLockingFailureException.class,
            maxAttempts = 5,
            backoff = @Backoff(delay = 25, multiplier = 2.0)
    )
    @Transactional
    public JournalEntry post(JournalEntryType type, Long tradeId, String description, List<PostingLine> lines) {
        assertBalanced(lines);

        JournalEntry entry = journalEntryRepository.save(new JournalEntry(type, tradeId, description));

        for (PostingLine line : lines) {
            // Re-read the account inside this transaction so we hold the
            // current @Version, then apply the balance delta and persist —
            // this is the write that optimistic locking guards.
            Account account = accountRepository.findById(line.account().getId())
                    .orElseThrow(() -> new IllegalStateException("Account vanished mid-transaction: " + line.account().getId()));

            if (line.direction() == Direction.DEBIT) {
                account.applyDebit(line.amount());
            } else {
                account.applyCredit(line.amount());
            }
            accountRepository.save(account);

            Posting posting = new Posting(entry, account, line.direction(), line.amount(), line.currency());
            postingRepository.save(posting);
            entry.getPostings().add(posting);
        }

        log.info("Posted journal entry {} type={} tradeId={} lines={}", entry.getId(), type, tradeId, lines.size());
        return entry;
    }

    /** Reverses a previously posted entry line-for-line (debit<->credit swapped), for CANCEL/FAIL flows. */
    @Transactional
    public JournalEntry reverse(JournalEntry original, String description) {
        List<PostingLine> reversedLines = original.getPostings().stream()
                .map(p -> new PostingLine(
                        p.getAccount(),
                        p.getDirection() == Direction.DEBIT ? Direction.CREDIT : Direction.DEBIT,
                        p.getAmount(),
                        p.getCurrency()))
                .toList();
        return post(JournalEntryType.REVERSAL, original.getTradeId(), description, reversedLines);
    }

    private void assertBalanced(List<PostingLine> lines) {
        BigDecimal debits = lines.stream()
                .filter(l -> l.direction() == Direction.DEBIT)
                .map(PostingLine::amount)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal credits = lines.stream()
                .filter(l -> l.direction() == Direction.CREDIT)
                .map(PostingLine::amount)
                .reduce(BigDecimal.ZERO, BigDecimal::add);

        if (debits.subtract(credits).abs().compareTo(EPSILON) > 0) {
            throw new UnbalancedEntryException(
                    "Journal entry not balanced: debits=" + debits + " credits=" + credits);
        }
        if (lines.isEmpty()) {
            throw new UnbalancedEntryException("Journal entry has no posting lines");
        }
    }

    public record PostingLine(Account account, Direction direction, BigDecimal amount, String currency) {
    }
}
