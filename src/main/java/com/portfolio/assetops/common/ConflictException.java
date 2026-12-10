package com.portfolio.assetops.common;

/**
 * A request is well-formed but conflicts with current state, e.g. a duplicate unique key
 * or an invalid lifecycle transition (HTTP 409).
 */
public class ConflictException extends RuntimeException {

    public ConflictException(String message) {
        super(message);
    }
}
