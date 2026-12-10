package com.portfolio.assetops.workorder;

import com.portfolio.assetops.workorder.WorkOrderDtos.WorkOrderFilter;
import jakarta.persistence.criteria.Predicate;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import org.springframework.data.jpa.domain.Specification;

/** Criteria-API search for work orders; all values are bound parameters. */
final class WorkOrderSpecifications {

    private WorkOrderSpecifications() {
    }

    static Specification<WorkOrder> matching(WorkOrderFilter f, LocalDate businessToday) {
        return (root, query, cb) -> {
            List<Predicate> p = new ArrayList<>();
            if (f.status() != null) {
                p.add(cb.equal(root.get("status"), f.status()));
            }
            if (f.active() != null) {
                var active = root.get("status").in(WorkOrderStatus.ACTIVE);
                p.add(f.active() ? active : cb.not(active));
            }
            if (f.assetId() != null) {
                p.add(cb.equal(root.get("asset").get("id"), f.assetId()));
            }
            if (f.siteId() != null) {
                p.add(cb.equal(root.get("asset").get("site").get("id"), f.siteId()));
            }
            if (f.planId() != null) {
                p.add(cb.equal(root.get("planId"), f.planId()));
            }
            if (f.assigneeId() != null) {
                p.add(cb.equal(root.get("assignee").get("id"), f.assigneeId()));
            }
            if (f.type() != null) {
                p.add(cb.equal(root.get("type"), f.type()));
            }
            if (f.priority() != null) {
                p.add(cb.equal(root.get("priority"), f.priority()));
            }
            if (f.dueFrom() != null) {
                p.add(cb.greaterThanOrEqualTo(root.get("dueDate"), f.dueFrom()));
            }
            if (f.dueTo() != null) {
                p.add(cb.lessThanOrEqualTo(root.get("dueDate"), f.dueTo()));
            }
            if (f.overdue() != null) {
                // Same definition as WorkOrder.isOverdue: active status and due before the business date.
                Predicate overdue = cb.and(
                        root.get("status").in(WorkOrderStatus.ACTIVE),
                        cb.lessThan(root.get("dueDate"), businessToday));
                p.add(f.overdue() ? overdue : cb.not(overdue));
            }
            return cb.and(p.toArray(Predicate[]::new));
        };
    }
}
