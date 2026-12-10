package com.portfolio.assetops.asset;

import com.portfolio.assetops.asset.AssetDtos.AssetFilter;
import jakarta.persistence.criteria.Predicate;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.springframework.data.jpa.domain.Specification;

/**
 * Translates an {@link AssetFilter} into a JPA Criteria query. All values are bound as
 * parameters (no string concatenation into SQL), and LIKE wildcards typed by the user are
 * escaped so that "%" or "_" match literally.
 */
final class AssetSpecifications {

    private static final char ESCAPE = '\\';

    private AssetSpecifications() {
    }

    static Specification<Asset> matching(AssetFilter filter) {
        return (root, query, cb) -> {
            List<Predicate> predicates = new ArrayList<>();
            if (filter.q() != null && !filter.q().isBlank()) {
                String pattern = "%" + escapeLike(filter.q().strip().toLowerCase(Locale.ROOT)) + "%";
                predicates.add(cb.or(
                        cb.like(cb.lower(root.get("assetCode")), pattern, ESCAPE),
                        cb.like(cb.lower(root.get("name")), pattern, ESCAPE)));
            }
            if (filter.siteId() != null) {
                predicates.add(cb.equal(root.get("site").get("id"), filter.siteId()));
            }
            if (filter.category() != null) {
                predicates.add(cb.equal(root.get("category"), filter.category()));
            }
            if (filter.criticality() != null) {
                predicates.add(cb.equal(root.get("criticality"), filter.criticality()));
            }
            if (filter.status() != null) {
                predicates.add(cb.equal(root.get("status"), filter.status()));
            }
            return cb.and(predicates.toArray(Predicate[]::new));
        };
    }

    static String escapeLike(String value) {
        return value.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    }
}
