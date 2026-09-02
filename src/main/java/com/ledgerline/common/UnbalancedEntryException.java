package com.ledgerline.common;

/** Thrown when a journal entry's debits and credits do not sum to the same amount. */
public class UnbalancedEntryException extends LedgerlineException {
    public UnbalancedEntryException(String message) {
        super(message);
    }
}
