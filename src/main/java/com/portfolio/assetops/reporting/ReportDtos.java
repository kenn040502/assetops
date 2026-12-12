package com.portfolio.assetops.reporting;

import com.portfolio.assetops.workorder.Priority;
import com.portfolio.assetops.workorder.WorkOrderStatus;
import com.portfolio.assetops.workorder.WorkOrderType;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import org.springframework.format.annotation.DateTimeFormat;

/** Shapes for the dashboard summary and the work order report. */
public final class ReportDtos {

    private ReportDtos() {
    }

    /**
     * Dashboard metrics. "Now" figures (assets, outstanding and overdue orders, failures awaiting a
     * corrective order) describe the current state. "Period" figures count events between
     * {@code from} and {@code to}, inclusive business dates. {@code upcomingMaintenance} counts active
     * plans due in the next {@code upcomingDays} days. Every figure honours the optional site filter.
     */
    public record Summary(
            LocalDate businessDate, Long siteId, LocalDate from, LocalDate to, int upcomingDays,
            long activeAssets, long outOfServiceAssets,
            long openOrders, long assignedOrders, long inProgressOrders, long outstandingOrders,
            long overdueOrders, long awaitingVerification,
            long ordersCreatedInPeriod, long ordersCompletedInPeriod,
            long upcomingMaintenance,
            long failedInspectionsInPeriod, long failuresAwaitingCorrection) {
    }

    /**
     * Work orders created and completed on each business date from {@code from} to {@code to}
     * inclusive, one entry per date (zero-filled). The totals equal the summary's period figures for
     * the same filters.
     */
    public record Trend(Long siteId, LocalDate from, LocalDate to, List<DailyCount> days) {
    }

    public record DailyCount(LocalDate date, long created, long completed) {
    }

    /** A technician's own figures for their dashboard. */
    public record TechnicianSummary(long assigned, long inProgress, long overdue, long awaitingVerification) {
    }

    /** Which date the report's from/to range applies to. */
    public enum DateField {
        DUE("Due date", "w.due_date"),
        CREATED("Created", "w.created_at"),
        COMPLETED("Completed", "w.completed_at");

        private final String label;
        private final String column;

        DateField(String label, String column) {
            this.label = label;
            this.column = column;
        }

        public String label() {
            return label;
        }

        /** Fixed SQL column; never derived from request text. */
        String column() {
            return column;
        }

        boolean isTimestamp() {
            return this != DUE;
        }
    }

    /** Work order report criteria; all optional. {@code dateField} defaults to the due date. */
    public record ReportFilter(WorkOrderStatus status, Long siteId,
                               @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                               @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
                               DateField dateField) {

        public DateField effectiveDateField() {
            return dateField == null ? DateField.DUE : dateField;
        }
    }

    public record ReportRow(long id, String assetCode, String assetName, String siteCode, WorkOrderType type,
                            Priority priority, WorkOrderStatus status, boolean overdue, LocalDate dueDate,
                            String assigneeName, String description, Instant createdAt, Instant completedAt,
                            String completionNotes, Instant verifiedAt, String verifiedByName) {
    }
}
