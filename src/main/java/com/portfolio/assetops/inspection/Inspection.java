package com.portfolio.assetops.inspection;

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

/**
 * A recorded inspection of one asset. The record itself is immutable; the only later change is
 * linking the corrective work order raised for a failure, which can happen at most once.
 */
@Entity
@Table(name = "inspections")
public class Inspection extends AuditableEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "asset_id", nullable = false, updatable = false)
    private Asset asset;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "inspector_id", nullable = false, updatable = false)
    private User inspector;

    @Column(name = "inspected_at", nullable = false, updatable = false)
    private Instant inspectedAt;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20, updatable = false)
    private InspectionOutcome outcome;

    @Column(length = 4000, updatable = false)
    private String notes;

    /** Kept as an id: the work order module does not know about inspections. Unique in the database. */
    @Column(name = "corrective_order_id")
    private Long correctiveOrderId;

    protected Inspection() {
        // for JPA
    }

    Inspection(Asset asset, User inspector, Instant inspectedAt, InspectionOutcome outcome, String notes) {
        this.asset = asset;
        this.inspector = inspector;
        this.inspectedAt = inspectedAt;
        this.outcome = outcome;
        this.notes = notes == null || notes.isBlank() ? null : notes.strip();
    }

    /** Only a failed inspection without a corrective order yet can get one. */
    void requireCorrectable() {
        if (outcome != InspectionOutcome.FAIL) {
            throw new ConflictException("Only failed inspections can raise a corrective work order");
        }
        if (correctiveOrderId != null) {
            throw new ConflictException("Inspection #" + id + " already has corrective work order #"
                    + correctiveOrderId);
        }
    }

    void linkCorrectiveOrder(long workOrderId) {
        requireCorrectable();
        this.correctiveOrderId = workOrderId;
    }

    public Long getId() {
        return id;
    }

    public Asset getAsset() {
        return asset;
    }

    public User getInspector() {
        return inspector;
    }

    public Instant getInspectedAt() {
        return inspectedAt;
    }

    public InspectionOutcome getOutcome() {
        return outcome;
    }

    public String getNotes() {
        return notes;
    }

    public Long getCorrectiveOrderId() {
        return correctiveOrderId;
    }
}
