package com.portfolio.assetops.inspection;

import com.portfolio.assetops.common.PageResponse;
import com.portfolio.assetops.inspection.InspectionDtos.CorrectiveOrderRequest;
import com.portfolio.assetops.inspection.InspectionDtos.InspectionFilter;
import com.portfolio.assetops.inspection.InspectionDtos.InspectionView;
import com.portfolio.assetops.inspection.InspectionDtos.RecordInspectionRequest;
import com.portfolio.assetops.security.AppUserPrincipal;
import com.portfolio.assetops.workorder.WorkOrderDtos.WorkOrderView;
import jakarta.validation.Valid;
import java.net.URI;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;

/** {@code /api/v1/inspections}. Anyone signed in records and reads; managers raise corrective orders. */
@RestController
@RequestMapping("/api/v1/inspections")
public class InspectionApiController {

    private final InspectionService service;

    public InspectionApiController(InspectionService service) {
        this.service = service;
    }

    /** Filters: assetId, siteId, outcome, awaitingCorrection, from, to (inclusive ISO business dates). */
    @GetMapping
    PageResponse<InspectionView> list(@ModelAttribute InspectionFilter filter,
                                      @RequestParam(required = false) Integer page,
                                      @RequestParam(required = false) Integer size,
                                      @RequestParam(required = false) String sort) {
        return PageResponse.of(service.search(filter, InspectionService.pageable(page, size, sort)));
    }

    @PostMapping
    ResponseEntity<InspectionView> record(@Valid @RequestBody RecordInspectionRequest request,
                                          @AuthenticationPrincipal AppUserPrincipal actor) {
        InspectionView created = service.record(request, actor);
        URI location = ServletUriComponentsBuilder.fromCurrentRequest().path("/{id}")
                .buildAndExpand(created.id()).toUri();
        return ResponseEntity.created(location).body(created);
    }

    @GetMapping("/{id}")
    InspectionView get(@PathVariable long id) {
        return service.get(id);
    }

    /** 201 with the new work order; repeating the call (even concurrently) gives 409. */
    @PostMapping("/{id}/corrective-order")
    ResponseEntity<WorkOrderView> correctiveOrder(@PathVariable long id,
                                                  @Valid @RequestBody CorrectiveOrderRequest request,
                                                  @AuthenticationPrincipal AppUserPrincipal actor) {
        WorkOrderView created = service.createCorrectiveOrder(id, request, actor);
        URI location = ServletUriComponentsBuilder.fromCurrentContextPath().path("/api/v1/work-orders/{id}")
                .buildAndExpand(created.id()).toUri();
        return ResponseEntity.created(location).body(created);
    }
}
