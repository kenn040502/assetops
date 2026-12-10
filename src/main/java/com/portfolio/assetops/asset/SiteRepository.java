package com.portfolio.assetops.asset;

import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface SiteRepository extends JpaRepository<Site, Long> {

    boolean existsByCode(String code);

    List<Site> findAllByOrderByCodeAsc();
}
