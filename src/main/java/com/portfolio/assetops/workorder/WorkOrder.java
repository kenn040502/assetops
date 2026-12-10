package com.portfolio.assetops.workorder;

import com.portfolio.assetops.asset.Asset;
import com.portfolio.assetops.common.AuditableEntity;
import com.portfolio.assetops.common.ConflictException;
import com.portfolio.assetops.user.User;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Set;

/**
 * A unit of maintenance work on one asset. The lifecycle is enforced here, in one place:
 * <pre>
 *   OPEN ──assign──▶ ASSIGNED ──start──▶ IN_PROGRESS ──complete──▶ COMPLETED ──verify──▶ VERIFIED
 *     │                │  ▲                                           │
 *     └──cancel──┐     │  └──────────────────reopen───────────────────┘
 *                ▼     ▼
 *              CANCELLED
 * </pre>
 * Any other transition throws {@link ConflictException} (HTTP 409). Who may perform each transition
 * is decided by {@link WorkOrderService}; this class only guards the state machine.
 */
@Entity
@Table(name = "work_orders")
public class WorkOrder extends AuditableEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "asset_id", nullable = false, updatable = false)
    private Asset asset;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "assignee_id")
    private User assignee;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "created_by", nullable = false, updatable = false)
    private User createdBy;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20, updatable = false)
    private WorkOrderType type;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 10)
    private Priority priority;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private WorkOrderStatus status = WorkOrderStatus.OPEN;

    @Column(nullable = false, length = 2000)
    private String description;

    @Column(name = "due_date", nullable = false)
    private LocalDate dueDate;

    @Column(name = "started_at")
    private Instant startedAt;

    @Column(name = "completion_notes", length = 4000)
    private String completionNotes;

    @Column(name = "completed_at")
    private Instant completedAt;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "verified_by")
    private User verifiedBy;

    @Column(name = "verified_at")
    private Instant verifiedAt;

    /** Reason given for the latest cancellation or reopening. */
    @Column(name = "status_reason", length = 500)
    private String statusReason;

    protected WorkOrder() {
        // for JPA
    }

    public WorkOrder(Asset asset, WorkOrderType type, Priority priority, String description, LocalDate dueDate,
                     User createdBy) {
        this.asset = asset;
        this.type = type;
        this.priority = priority;
        this.description = description.strip();
        this.dueDate = dueDate;
        this.createdBy = createdBy;
    }

    /** Derived, never stored: due before the current business date and work still outstanding. */
    public boolean isOverdue(LocalDate businessToday) {
        return status.isActive() && dueDate.isBefore(businessToday);
    }

    // ---- lifecycle transitions ---------------------------------------------------------------

    /** OPEN or ASSIGNED → ASSIGNED. Re-assigning an ASSIGNED order hands it to another technician. */
    void assign(User technician) {
        require("assign", WorkOrderStatus.OPEN, WorkOrderStatus.ASSIGNED);
        this.assignee = technician;
        this.status = WorkOrderStatus.ASSIGNED;
    }

    /** ASSIGNED → IN_PROGRESS. */
    void start(Instant now) {
        require("start", WorkOrderStatus.ASSIGNED);
        this.startedAt = now;
        this.status = WorkOrderStatus.IN_PROGRESS;
    }

    /** IN_PROGRESS → COMPLETED. Notes are validated by the service after this status check. */
    void complete(String notes, Instant now) {
        require("complete", WorkOrderStatus.IN_PROGRESS);
        this.completionNotes = notes.strip();
        this.completedAt = now;
        this.status = WorkOrderStatus.COMPLETED;
    }

    /** COMPLETED → VERIFIED. */
    void verify(User verifier, Instant now) {
        require("verify", WorkOrderStatus.COMPLETED);
        this.verifiedBy = verifier;
        this.verifiedAt = now;
        this.status = WorkOrderStatus.VERIFIED;
    }

    /**
     * COMPLETED → ASSIGNED, back to the same technician. The rejected completion notes are kept
     * in the event history; the row is cleared so the next completion starts fresh.
     */
    void reopen(String reason) {
        require("reopen", WorkOrderStatus.COMPLETED);
        this.statusReason = reason.strip();
        this.completionNotes = null;
        this.completedAt = null;
        this.startedAt = null;
        this.status = WorkOrderStatus.ASSIGNED;
    }

    /** OPEN or ASSIGNED → CANCELLED. Work already started must be completed (and can then be reopened). */
    void cancel(String reason) {
        require("cancel", WorkOrderStatus.OPEN, WorkOrderStatus.ASSIGNED);
        this.statusReason = reason.strip();
        this.status = WorkOrderStatus.CANCELLED;
    }

    /** Throws if this transition's precondition is not met; the service also calls it to check before validating input. */
    void require(String action, WorkOrderStatus... allowed) {
        if (!Set.of(allowed).contains(status)) {
            throw new ConflictException("Cannot " + action + " a work order that is " + status.label().toLowerCase());
        }
    }

    // ---- accessors ---------------------------------------------------------------------------

    public Long getId() {
        return id;
    }

    public Asset getAsset() {
        return asset;
    }

    public User getAssignee() {
        return assignee;
    }

    public boolean isAssignedTo(long userId) {
        return assignee != null && assignee.getId() == userId;
    }

    public User getCreatedBy() {
        return createdBy;
    }

    public WorkOrderType getType() {
        return type;
    }

    public Priority getPriority() {
        return priority;
    }

    public WorkOrderStatus getStatus() {
        return status;
    }

    public String getDescription() {
        return description;
    }

    public LocalDate getDueDate() {
        return dueDate;
    }

    public Instant getStartedAt() {
        return startedAt;
    }

    public String getCompletionNotes() {
        return completionNotes;
    }

    public Instant getCompletedAt() {
        return completedAt;
    }

    public User getVerifiedBy() {
        return verifiedBy;
    }

    public Instant getVerifiedAt() {
        return verifiedAt;
    }

    public String getStatusReason() {
        return statusReason;
    }
}
