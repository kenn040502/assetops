package com.portfolio.assetops.workorder;

import java.util.Optional;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.lang.NonNull;
import org.springframework.lang.Nullable;

public interface WorkOrderRepository extends JpaRepository<WorkOrder, Long>, JpaSpecificationExecutor<WorkOrder> {

    /** List rows show asset, site and assignee: fetch them in the same query. */
    @Override
    @NonNull
    @EntityGraph(attributePaths = {"asset", "asset.site", "assignee"})
    Page<WorkOrder> findAll(@Nullable Specification<WorkOrder> spec, @NonNull Pageable pageable);

    @EntityGraph(attributePaths = {"asset", "asset.site", "assignee", "createdBy", "verifiedBy"})
    Optional<WorkOrder> findDetailedById(Long id);
}
