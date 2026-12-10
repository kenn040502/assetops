package com.portfolio.assetops.workorder;

import java.util.EnumSet;
import java.util.Set;

public enum WorkOrderStatus {
    OPEN("Open", "badge-blue"),
    ASSIGNED("Assigned", "badge-blue"),
    IN_PROGRESS("In progress", "badge-amber"),
    COMPLETED("Completed", "badge-green"),
    VERIFIED("Verified", "badge-green"),
    CANCELLED("Cancelled", "badge-grey");

    /** Statuses in which work is still outstanding; only these can be overdue. */
    public static final Set<WorkOrderStatus> ACTIVE = EnumSet.of(OPEN, ASSIGNED, IN_PROGRESS);

    private final String label;
    private final String badge;

    WorkOrderStatus(String label, String badge) {
        this.label = label;
        this.badge = badge;
    }

    public String label() {
        return label;
    }

    public String badge() {
        return badge;
    }

    public boolean isActive() {
        return ACTIVE.contains(this);
    }
}
