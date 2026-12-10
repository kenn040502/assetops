package com.portfolio.assetops.inspection;

import com.portfolio.assetops.inspection.InspectionDtos.InspectionFilter;
import jakarta.persistence.criteria.Predicate;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import org.springframework.data.jpa.domain.Specification;

/** Criteria-API search for inspections. Date filters are business dates, converted to UTC instants. */
final class InspectionSpecifications {

    private InspectionSpecifications() {
    }

    static Specification<Inspection> matching(InspectionFilter f, ZoneId businessZone) {
        return (root, query, cb) -> {
            List<Predicate> p = new ArrayList<>();
            if (f.assetId() != null) {
                p.add(cb.equal(root.get("asset").get("id"), f.assetId()));
            }
            if (f.siteId() != null) {
                p.add(cb.equal(root.get("asset").get("site").get("id"), f.siteId()));
            }
            if (f.outcome() != null) {
                p.add(cb.equal(root.get("outcome"), f.outcome()));
            }
            if (Boolean.TRUE.equals(f.awaitingCorrection())) {
                p.add(cb.equal(root.get("outcome"), InspectionOutcome.FAIL));
                p.add(cb.isNull(root.get("correctiveOrderId")));
            }
            if (f.from() != null) {
                p.add(cb.greaterThanOrEqualTo(root.get("inspectedAt"), f.from().atStartOfDay(businessZone).toInstant()));
            }
            if (f.to() != null) {
                LocalDate dayAfter = f.to().plusDays(1);
                p.add(cb.lessThan(root.get("inspectedAt"), dayAfter.atStartOfDay(businessZone).toInstant()));
            }
            return cb.and(p.toArray(Predicate[]::new));
        };
    }
}
