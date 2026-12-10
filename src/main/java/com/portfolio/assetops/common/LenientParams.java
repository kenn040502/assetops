package com.portfolio.assetops.common;

/**
 * Lenient parsing for browser list filters: an unparseable value (for example from a stale
 * bookmark) becomes {@code null}, i.e. "no filter", instead of failing the page. The JSON API
 * does not use this; it rejects bad input with 400.
 */
public final class LenientParams {

    private LenientParams() {
    }

    public static Long toLong(String value) {
        try {
            return value == null || value.isBlank() ? null : Long.valueOf(value.strip());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    public static <E extends Enum<E>> E toEnum(Class<E> type, String value) {
        try {
            return value == null || value.isBlank() ? null : Enum.valueOf(type, value.strip());
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    /** Only the literal "true" enables a boolean filter. */
    public static Boolean toTrueOrNull(String value) {
        return "true".equalsIgnoreCase(value == null ? null : value.strip()) ? Boolean.TRUE : null;
    }
}
