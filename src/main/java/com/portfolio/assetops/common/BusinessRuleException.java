package com.portfolio.assetops.common;

/**
 * Input that passes syntactic validation but violates a business rule that is the
 * caller's fault, e.g. completing an order without notes (HTTP 400).
 */
public class BusinessRuleException extends RuntimeException {

    private final String field;

    public BusinessRuleException(String field, String message) {
        super(message);
        this.field = field;
    }

    /** The form/request field the problem relates to, or {@code null} if global. */
    public String getField() {
        return field;
    }
}
