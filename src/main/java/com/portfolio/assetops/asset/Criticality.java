package com.portfolio.assetops.asset;

/** How severe the consequence of this asset failing is. Drives prioritisation of maintenance. */
public enum Criticality {
    LOW("Low", "badge-grey"),
    MEDIUM("Medium", "badge-blue"),
    HIGH("High", "badge-amber"),
    CRITICAL("Critical", "badge-red");

    private final String label;
    private final String badge;

    Criticality(String label, String badge) {
        this.label = label;
        this.badge = badge;
    }

    public String label() {
        return label;
    }

    /** CSS class used by templates. */
    public String badge() {
        return badge;
    }
}
