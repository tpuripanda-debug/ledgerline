package com.ledgerline.ledger;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.math.BigDecimal;
import java.time.Instant;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.UpdateTimestamp;

/**
 * A ledger account (cash, securities, receivable, payable or suspense).
 * {@link #version} is the JPA optimistic-lock column: two concurrent
 * postings racing to update the same account's balance will have one of
 * them fail with {@link org.springframework.orm.ObjectOptimisticLockingFailureException}
 * on commit, forcing a re-read-and-retry rather than a lost update.
 */
@Entity
@Table(name = "accounts")
public class Account {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "account_number", nullable = false, unique = true)
    private String accountNumber;

    @Enumerated(EnumType.STRING)
    @Column(name = "account_type", nullable = false)
    private AccountType accountType;

    @Column(name = "owner", nullable = false)
    private String owner;

    @Column(name = "currency", nullable = false)
    private String currency;

    @Column(name = "balance", nullable = false, precision = 20, scale = 6)
    private BigDecimal balance = BigDecimal.ZERO;

    @Version
    @Column(name = "version", nullable = false)
    private Long version;

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @UpdateTimestamp
    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected Account() {
    }

    public Account(String accountNumber, AccountType accountType, String owner, String currency) {
        this.accountNumber = accountNumber;
        this.accountType = accountType;
        this.owner = owner;
        this.currency = currency;
        this.balance = BigDecimal.ZERO;
    }

    /** Debits increase CASH/SECURITIES/RECEIVABLE, decrease PAYABLE, per normal balance rules. */
    public void applyDebit(BigDecimal amount) {
        if (increasesOnDebit()) {
            this.balance = this.balance.add(amount);
        } else {
            this.balance = this.balance.subtract(amount);
        }
    }

    public void applyCredit(BigDecimal amount) {
        if (increasesOnDebit()) {
            this.balance = this.balance.subtract(amount);
        } else {
            this.balance = this.balance.add(amount);
        }
    }

    private boolean increasesOnDebit() {
        return accountType == AccountType.CASH
                || accountType == AccountType.SECURITIES
                || accountType == AccountType.RECEIVABLE;
    }

    public Long getId() {
        return id;
    }

    public String getAccountNumber() {
        return accountNumber;
    }

    public AccountType getAccountType() {
        return accountType;
    }

    public String getOwner() {
        return owner;
    }

    public String getCurrency() {
        return currency;
    }

    public BigDecimal getBalance() {
        return balance;
    }

    public Long getVersion() {
        return version;
    }
}
