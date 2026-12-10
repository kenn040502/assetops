package com.portfolio.assetops.audit;

import com.portfolio.assetops.audit.AuditAction.EntityType;
import java.time.Instant;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/**
 * Deliberately not a {@code JpaRepository}: it exposes insert and read only, so no application code
 * can update or delete audit records.
 */
public interface AuditEventRepository extends Repository<AuditEvent, Long> {

    AuditEvent save(AuditEvent event);

    long count();

    @EntityGraph(attributePaths = "actor")
    @Query("""
            select e from AuditEvent e
            where (:action is null or e.action = :action)
              and (:entityType is null or e.entityType = :entityType)
              and (:entityId is null or e.entityId = :entityId)
              and (:actorId is null or e.actor.id = :actorId)
              and (:from is null or e.occurredAt >= :from)
              and (:to is null or e.occurredAt < :to)""")
    Page<AuditEvent> search(@Param("action") AuditAction action, @Param("entityType") EntityType entityType,
                            @Param("entityId") Long entityId, @Param("actorId") Long actorId,
                            @Param("from") Instant from, @Param("to") Instant to, Pageable pageable);
}
