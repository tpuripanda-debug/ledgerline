package com.ledgerline.common;

/** Base type for all domain exceptions in the service. */
public class LedgerlineException extends RuntimeException {

    public LedgerlineException(String message) {
        super(message);
    }

    public LedgerlineException(String message, Throwable cause) {
        super(message, cause);
    }
}
