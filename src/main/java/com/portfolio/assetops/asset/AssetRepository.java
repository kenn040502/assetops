package com.portfolio.assetops.asset;

import java.util.List;
import java.util.Optional;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.lang.NonNull;
import org.springframework.lang.Nullable;

public interface AssetRepository extends JpaRepository<Asset, Long>, JpaSpecificationExecutor<Asset> {

    boolean existsByAssetCode(String assetCode);

    Optional<Asset> findByAssetCode(String assetCode);

    /** Loads the site in the same query: list pages show site code/name for every row (no N+1). */
    @Override
    @EntityGraph(attributePaths = "site")
    @NonNull
    Page<Asset> findAll(@Nullable Specification<Asset> spec, @NonNull Pageable pageable);

    @EntityGraph(attributePaths = "site")
    Optional<Asset> findWithSiteById(Long id);

    @EntityGraph(attributePaths = "site")
    List<Asset> findByStatusNotOrderByAssetCodeAsc(AssetStatus status);
}
