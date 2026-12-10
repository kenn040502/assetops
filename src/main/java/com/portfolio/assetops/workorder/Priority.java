package com.portfolio.assetops.workorder;

public enum Priority {
    LOW("Low", "badge-grey"),
    MEDIUM("Medium", "badge-blue"),
    HIGH("High", "badge-amber"),
    URGENT("Urgent", "badge-red");

    private final String label;
    private final String badge;

    Priority(String label, String badge) {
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
