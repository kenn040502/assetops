package com.portfolio.assetops.asset;

/**
 * Operational status. {@link #RETIRED} replaces deletion and is terminal: a retired asset keeps
 * its history but can no longer be edited.
 */
public enum AssetStatus {
    ACTIVE("Active", "badge-green"),
    OUT_OF_SERVICE("Out of service", "badge-amber"),
    RETIRED("Retired", "badge-grey");

    private final String label;
    private final String badge;

    AssetStatus(String label, String badge) {
        this.label = label;
        this.badge = badge;
    }

    public String label() {
        return label;
    }

    public String badge() {
        return badge;
    }
}
