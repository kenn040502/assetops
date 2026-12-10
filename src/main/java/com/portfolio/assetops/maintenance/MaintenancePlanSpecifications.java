package com.portfolio.assetops.maintenance;

import com.portfolio.assetops.maintenance.MaintenanceDtos.PlanFilter;
import jakarta.persistence.criteria.Predicate;
import java.util.ArrayList;
import java.util.List;
import org.springframework.data.jpa.domain.Specification;

/** Criteria-API search for maintenance plans; all values are bound parameters. */
final class MaintenancePlanSpecifications {

    private MaintenancePlanSpecifications() {
    }

    static Specification<MaintenancePlan> matching(PlanFilter f) {
        return (root, query, cb) -> {
            List<Predicate> p = new ArrayList<>();
            if (f.assetId() != null) {
                p.add(cb.equal(root.get("asset").get("id"), f.assetId()));
            }
            if (f.siteId() != null) {
                p.add(cb.equal(root.get("asset").get("site").get("id"), f.siteId()));
            }
            if (f.active() != null) {
                p.add(cb.equal(root.get("active"), f.active()));
            }
            if (f.dueBefore() != null) {
                p.add(cb.lessThanOrEqualTo(root.get("nextDueDate"), f.dueBefore()));
            }
            return cb.and(p.toArray(Predicate[]::new));
        };
    }
}
