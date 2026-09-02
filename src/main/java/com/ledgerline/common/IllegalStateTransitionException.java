package com.ledgerline.common;

/** Thrown when a trade lifecycle transition is not allowed from the current status. */
public class IllegalStateTransitionException extends LedgerlineException {
    public IllegalStateTransitionException(String message) {
        super(message);
    }
}
