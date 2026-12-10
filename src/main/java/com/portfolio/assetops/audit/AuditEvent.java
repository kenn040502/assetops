package com.portfolio.assetops.audit;

import com.portfolio.assetops.audit.AuditAction.EntityType;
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
import org.hibernate.annotations.Immutable;

/** One audit record. Immutable: Hibernate never issues UPDATEs for it, and there is no delete path. */
@Entity
@Immutable
@Table(name = "audit_events")
public class AuditEvent {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "actor_id", updatable = false)
    private User actor;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 50, updatable = false)
    private AuditAction action;

    @Enumerated(EnumType.STRING)
    @Column(name = "entity_type", nullable = false, length = 30, updatable = false)
    private EntityType entityType;

    @Column(name = "entity_id", updatable = false)
    private Long entityId;

    @Column(name = "occurred_at", nullable = false, updatable = false)
    private Instant occurredAt;

    @Column(length = 2000, updatable = false)
    private String details;

    protected AuditEvent() {
        // for JPA
    }

    AuditEvent(User actor, AuditAction action, Long entityId, Instant occurredAt, String details) {
        this.actor = actor;
        this.action = action;
        this.entityType = action.entityType();
        this.entityId = entityId;
        this.occurredAt = occurredAt;
        this.details = details;
    }

    public Long getId() {
        return id;
    }

    public User getActor() {
        return actor;
    }

    public AuditAction getAction() {
        return action;
    }

    public EntityType getEntityType() {
        return entityType;
    }

    public Long getEntityId() {
        return entityId;
    }

    public Instant getOccurredAt() {
        return occurredAt;
    }

    public String getDetails() {
        return details;
    }
}
