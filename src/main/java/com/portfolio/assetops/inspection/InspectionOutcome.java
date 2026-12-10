package com.portfolio.assetops.inspection;

public enum InspectionOutcome {
    PASS("Pass", "badge-green"),
    FAIL("Fail", "badge-red"),
    NOT_APPLICABLE("Not applicable", "badge-grey");

    private final String label;
    private final String badge;

    InspectionOutcome(String label, String badge) {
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
