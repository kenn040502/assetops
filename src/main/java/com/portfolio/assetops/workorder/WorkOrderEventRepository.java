package com.portfolio.assetops.workorder;

import java.util.List;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;

public interface WorkOrderEventRepository extends JpaRepository<WorkOrderEvent, Long> {

    @EntityGraph(attributePaths = "actor")
    List<WorkOrderEvent> findByWorkOrderIdOrderByOccurredAtAscIdAsc(Long workOrderId);
}
