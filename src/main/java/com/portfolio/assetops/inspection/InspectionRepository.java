package com.portfolio.assetops.inspection;

import jakarta.persistence.LockModeType;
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

public interface InspectionRepository extends JpaRepository<Inspection, Long>, JpaSpecificationExecutor<Inspection> {

    @Override
    @NonNull
    @EntityGraph(attributePaths = {"asset", "asset.site", "inspector"})
    Page<Inspection> findAll(@Nullable Specification<Inspection> spec, @NonNull Pageable pageable);

    @EntityGraph(attributePaths = {"asset", "asset.site", "inspector"})
    Optional<Inspection> findDetailedById(Long id);

    /** {@code SELECT … FOR UPDATE}: concurrent corrective-order requests for one inspection take turns. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select i from Inspection i join fetch i.asset a join fetch a.site join fetch i.inspector "
            + "where i.id = :id")
    Optional<Inspection> lockById(@Param("id") Long id);
}
