package com.portfolio.assetops.workorder;

public enum WorkOrderType {
    /** Fixing a fault that has been found. */
    CORRECTIVE("Corrective"),
    /** Planned maintenance to prevent faults (generated from maintenance plans in Phase 4). */
    PREVENTIVE("Preventive");

    private final String label;

    WorkOrderType(String label) {
        this.label = label;
    }

    public String label() {
        return label;
    }
}
