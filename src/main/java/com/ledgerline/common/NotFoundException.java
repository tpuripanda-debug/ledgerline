package com.ledgerline.common;

/** Thrown when a requested entity does not exist. */
public class NotFoundException extends LedgerlineException {
    public NotFoundException(String message) {
        super(message);
    }
}
