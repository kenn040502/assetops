package com.portfolio.assetops.maintenance;

import com.portfolio.assetops.asset.Asset;
import com.portfolio.assetops.common.AuditableEntity;
import com.portfolio.assetops.user.User;
import com.portfolio.assetops.workorder.Priority;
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
import java.time.LocalDate;

/**
 * A recurring preventive task on one asset: every {@code intervalDays}, starting at
 * {@code nextDueDate}. Generation turns the next occurrence into a work order and then advances
 * {@code nextDueDate} by one interval, in the same transaction.
 */
@Entity
@Table(name = "maintenance_plans")
public class MaintenancePlan extends AuditableEntity {

    public static final int MAX_INTERVAL_DAYS = 3650;

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "asset_id", nullable = false, updatable = false)
    private Asset asset;

    @Column(nullable = false, length = 200)
    private String title;

    @Column(length = 2000)
    private String instructions;

    @Column(name = "interval_days", nullable = false)
    private int intervalDays;

    @Column(name = "next_due_date", nullable = false)
    private LocalDate nextDueDate;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 10)
    private Priority priority;

    @Column(nullable = false)
    private boolean active = true;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "created_by", nullable = false, updatable = false)
    private User createdBy;

    protected MaintenancePlan() {
        // for JPA
    }

    MaintenancePlan(Asset asset, String title, String instructions, int intervalDays, LocalDate nextDueDate,
                    Priority priority, User createdBy) {
        this.asset = asset;
        this.createdBy = createdBy;
        update(title, instructions, intervalDays, nextDueDate, priority, true);
    }

    void update(String title, String instructions, int intervalDays, LocalDate nextDueDate, Priority priority,
                boolean active) {
        if (intervalDays < 1 || intervalDays > MAX_INTERVAL_DAYS) {
            throw new IllegalArgumentException("intervalDays out of range: " + intervalDays);
        }
        this.title = title.strip();
        this.instructions = instructions == null || instructions.isBlank() ? null : instructions.strip();
        this.intervalDays = intervalDays;
        this.nextDueDate = nextDueDate;
        this.priority = priority;
        this.active = active;
    }

    /** Moves to the following occurrence. Called only after the current one has been handled. */
    void advance() {
        nextDueDate = nextDueDate.plusDays(intervalDays);
    }

    /** Text of the generated work order: the title, then the standing instructions if any. */
    String workOrderDescription() {
        String text = instructions == null ? title : title + "\n\n" + instructions;
        return text.length() <= 2000 ? text : text.substring(0, 2000);
    }

    public Long getId() {
        return id;
    }

    public Asset getAsset() {
        return asset;
    }

    public String getTitle() {
        return title;
    }

    public String getInstructions() {
        return instructions;
    }

    public int getIntervalDays() {
        return intervalDays;
    }

    public LocalDate getNextDueDate() {
        return nextDueDate;
    }

    public Priority getPriority() {
        return priority;
    }

    public boolean isActive() {
        return active;
    }

    public User getCreatedBy() {
        return createdBy;
    }
}
