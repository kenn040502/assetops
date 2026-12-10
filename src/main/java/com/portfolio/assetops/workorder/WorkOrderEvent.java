package com.portfolio.assetops.workorder;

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

/** One immutable entry in a work order's lifecycle history. Never updated or deleted. */
@Entity
@Table(name = "work_order_events")
public class WorkOrderEvent {

    public enum Action {
        CREATED, ASSIGNED, STARTED, COMPLETED, VERIFIED, REOPENED, CANCELLED
    }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "work_order_id", nullable = false, updatable = false)
    private WorkOrder workOrder;

    /** Null for events recorded by the maintenance scheduler (no human actor). */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "actor_id", updatable = false)
    private User actor;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20, updatable = false)
    private Action action;

    @Enumerated(EnumType.STRING)
    @Column(name = "from_status", length = 20, updatable = false)
    private WorkOrderStatus fromStatus;

    @Enumerated(EnumType.STRING)
    @Column(name = "to_status", nullable = false, length = 20, updatable = false)
    private WorkOrderStatus toStatus;

    @Column(length = 4000, updatable = false)
    private String note;

    @Column(name = "occurred_at", nullable = false, updatable = false)
    private Instant occurredAt;

    protected WorkOrderEvent() {
        // for JPA
    }

    WorkOrderEvent(WorkOrder workOrder, User actor, Action action, WorkOrderStatus fromStatus,
                   WorkOrderStatus toStatus, String note, Instant occurredAt) {
        this.workOrder = workOrder;
        this.actor = actor;
        this.action = action;
        this.fromStatus = fromStatus;
        this.toStatus = toStatus;
        this.note = note;
        this.occurredAt = occurredAt;
    }

    public Long getId() {
        return id;
    }

    public User getActor() {
        return actor;
    }

    public Action getAction() {
        return action;
    }

    public WorkOrderStatus getFromStatus() {
        return fromStatus;
    }

    public WorkOrderStatus getToStatus() {
        return toStatus;
    }

    public String getNote() {
        return note;
    }

    public Instant getOccurredAt() {
        return occurredAt;
    }
}
