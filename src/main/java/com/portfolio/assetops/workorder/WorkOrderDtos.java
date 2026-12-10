package com.portfolio.assetops.workorder;

import com.portfolio.assetops.user.User;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import org.springframework.format.annotation.DateTimeFormat;

/** Request/response shapes for work orders. */
public final class WorkOrderDtos {

    private WorkOrderDtos() {
    }

    /**
     * Read model. {@code overdue} is computed from the business date at read time.
     * {@code history} is present only on single-order reads.
     */
    public record WorkOrderView(
            Long id, Long assetId, String assetCode, String assetName, Long siteId, String siteCode,
            Long planId, LocalDate scheduledFor,
            WorkOrderType type, Priority priority, WorkOrderStatus status, boolean overdue,
            String description, LocalDate dueDate,
            Long assigneeId, String assigneeName,
            Instant startedAt, String completionNotes, Instant completedAt,
            Long verifiedById, String verifiedByName, Instant verifiedAt,
            String statusReason, Long createdById, String createdByName,
            long version, Instant createdAt, Instant updatedAt,
            List<EventView> history) {

        static WorkOrderView from(WorkOrder wo, LocalDate businessToday, List<EventView> history) {
            var asset = wo.getAsset();
            User assignee = wo.getAssignee();
            User verifier = wo.getVerifiedBy();
            User creator = wo.getCreatedBy();
            return new WorkOrderView(
                    wo.getId(), asset.getId(), asset.getAssetCode(), asset.getName(),
                    asset.getSite().getId(), asset.getSite().getCode(),
                    wo.getPlanId(), wo.getScheduledFor(),
                    wo.getType(), wo.getPriority(), wo.getStatus(), wo.isOverdue(businessToday),
                    wo.getDescription(), wo.getDueDate(),
                    assignee == null ? null : assignee.getId(), assignee == null ? null : assignee.getDisplayName(),
                    wo.getStartedAt(), wo.getCompletionNotes(), wo.getCompletedAt(),
                    verifier == null ? null : verifier.getId(), verifier == null ? null : verifier.getDisplayName(),
                    wo.getVerifiedAt(), wo.getStatusReason(),
                    creator == null ? null : creator.getId(),
                    creator == null ? SCHEDULER : creator.getDisplayName(),
                    wo.getVersion(), wo.getCreatedAt(), wo.getUpdatedAt(), history);
        }
    }

    /** Display name for changes made by the daily maintenance job rather than a person. */
    public static final String SCHEDULER = "Maintenance scheduler";

    public record EventView(WorkOrderEvent.Action action, WorkOrderStatus fromStatus, WorkOrderStatus toStatus,
                            Long actorId, String actorName, String note, Instant occurredAt) {

        static EventView from(WorkOrderEvent e) {
            User actor = e.getActor();
            return new EventView(e.getAction(), e.getFromStatus(), e.getToStatus(),
                    actor == null ? null : actor.getId(), actor == null ? SCHEDULER : actor.getDisplayName(),
                    e.getNote(), e.getOccurredAt());
        }
    }

    /**
     * Search criteria; all optional. For technicians the service forces {@code assigneeId} to the
     * caller, so they only ever see their own work.
     */
    public record WorkOrderFilter(
            WorkOrderStatus status, Boolean active, Long assetId, Long siteId, Long assigneeId, WorkOrderType type,
            Priority priority, Boolean overdue,
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate dueFrom,
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate dueTo,
            Long planId) {

        public static WorkOrderFilter empty() {
            return new WorkOrderFilter(null, null, null, null, null, null, null, null, null, null, null);
        }

        /** Orders generated from one maintenance plan. */
        public static WorkOrderFilter forPlan(long planId) {
            return new WorkOrderFilter(null, null, null, null, null, null, null, null, null, null, planId);
        }

        /** Outstanding work (OPEN, ASSIGNED, IN_PROGRESS) for one assignee, e.g. a technician's queue. */
        public static WorkOrderFilter activeFor(Long assigneeId) {
            return new WorkOrderFilter(null, true, null, null, assigneeId, null, null, null, null, null, null);
        }

        WorkOrderFilter withAssignee(Long assignee) {
            return new WorkOrderFilter(status, active, assetId, siteId, assignee, type, priority, overdue, dueFrom,
                    dueTo, planId);
        }
    }

    /** Create request (API body and web form). An optional assignee assigns the order immediately. */
    public static class CreateWorkOrderRequest {

        @NotNull
        private Long assetId;

        @NotNull
        private WorkOrderType type = WorkOrderType.CORRECTIVE;

        @NotNull
        private Priority priority = Priority.MEDIUM;

        @NotBlank
        @Size(max = 2000)
        private String description;

        @NotNull
        @DateTimeFormat(iso = DateTimeFormat.ISO.DATE)
        private LocalDate dueDate;

        private Long assigneeId;

        public Long getAssetId() {
            return assetId;
        }

        public void setAssetId(Long assetId) {
            this.assetId = assetId;
        }

        public WorkOrderType getType() {
            return type;
        }

        public void setType(WorkOrderType type) {
            this.type = type;
        }

        public Priority getPriority() {
            return priority;
        }

        public void setPriority(Priority priority) {
            this.priority = priority;
        }

        public String getDescription() {
            return description;
        }

        public void setDescription(String description) {
            this.description = description;
        }

        public LocalDate getDueDate() {
            return dueDate;
        }

        public void setDueDate(LocalDate dueDate) {
            this.dueDate = dueDate;
        }

        public Long getAssigneeId() {
            return assigneeId;
        }

        public void setAssigneeId(Long assigneeId) {
            this.assigneeId = assigneeId;
        }
    }

    // Every lifecycle action carries the version the caller last saw (optimistic locking).

    public record AssignRequest(@NotNull Long assigneeId, @NotNull Long version) {
    }

    public record VersionRequest(@NotNull Long version) {
    }

    /** Notes are checked by the service after the status check, so completing an OPEN order is 409, not 400. */
    public record CompleteRequest(@Size(max = 4000) String completionNotes, @NotNull Long version) {
    }

    /** Reason for cancel/reopen; required, checked after the status check like completion notes. */
    public record ReasonRequest(@Size(max = 500) String reason, @NotNull Long version) {
    }
}
