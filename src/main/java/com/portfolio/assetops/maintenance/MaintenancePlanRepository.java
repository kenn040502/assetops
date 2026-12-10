package com.portfolio.assetops.maintenance;

import jakarta.persistence.LockModeType;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.lang.NonNull;
import org.springframework.lang.Nullable;

public interface MaintenancePlanRepository
        extends JpaRepository<MaintenancePlan, Long>, JpaSpecificationExecutor<MaintenancePlan> {

    @Override
    @NonNull
    @EntityGraph(attributePaths = {"asset", "asset.site"})
    Page<MaintenancePlan> findAll(@Nullable Specification<MaintenancePlan> spec, @NonNull Pageable pageable);

    @EntityGraph(attributePaths = {"asset", "asset.site", "createdBy"})
    Optional<MaintenancePlan> findDetailedById(Long id);

    /**
     * {@code SELECT … FOR UPDATE}: serializes generation for one plan. A second generator waits here
     * and then reads the already-advanced {@code nextDueDate}.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select p from MaintenancePlan p join fetch p.asset a join fetch a.site where p.id = :id")
    Optional<MaintenancePlan> lockById(@Param("id") Long id);

    /** Active plans with an occurrence on or before {@code until}; uses ix_maintenance_plans_active_due. */
    @Query("select p.id from MaintenancePlan p where p.active = true and p.nextDueDate <= :until "
            + "order by p.nextDueDate, p.id")
    List<Long> findDueIds(@Param("until") LocalDate until);
}
