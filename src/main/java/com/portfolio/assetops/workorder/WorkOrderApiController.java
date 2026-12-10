package com.portfolio.assetops.workorder;

import com.portfolio.assetops.common.PageResponse;
import com.portfolio.assetops.security.AppUserPrincipal;
import com.portfolio.assetops.workorder.WorkOrderDtos.AssignRequest;
import com.portfolio.assetops.workorder.WorkOrderDtos.CompleteRequest;
import com.portfolio.assetops.workorder.WorkOrderDtos.CreateWorkOrderRequest;
import com.portfolio.assetops.workorder.WorkOrderDtos.ReasonRequest;
import com.portfolio.assetops.workorder.WorkOrderDtos.VersionRequest;
import com.portfolio.assetops.workorder.WorkOrderDtos.WorkOrderFilter;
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

/**
 * {@code /api/v1/work-orders}. Lifecycle changes are explicit action endpoints (POST …/assign,
 * …/start, …) rather than a generic PATCH of {@code status}, so each transition has its own
 * permission, input and validation. Every action body carries {@code version}.
 * Technicians only see their own assignments; other orders return 404.
 */
@RestController
@RequestMapping("/api/v1/work-orders")
public class WorkOrderApiController {

    private final WorkOrderService service;

    public WorkOrderApiController(WorkOrderService service) {
        this.service = service;
    }

    /** Filters: status, active, assetId, siteId, assigneeId, type, priority, overdue, dueFrom, dueTo (ISO dates). */
    @GetMapping
    PageResponse<WorkOrderView> list(@ModelAttribute WorkOrderFilter filter,
                                     @RequestParam(required = false) Integer page,
                                     @RequestParam(required = false) Integer size,
                                     @RequestParam(required = false) String sort,
                                     @AuthenticationPrincipal AppUserPrincipal actor) {
        return PageResponse.of(service.search(filter, WorkOrderService.pageable(page, size, sort), actor));
    }

    @PostMapping
    ResponseEntity<WorkOrderView> create(@Valid @RequestBody CreateWorkOrderRequest request,
                                         @AuthenticationPrincipal AppUserPrincipal actor) {
        WorkOrderView created = service.create(request, actor);
        URI location = ServletUriComponentsBuilder.fromCurrentRequest().path("/{id}")
                .buildAndExpand(created.id()).toUri();
        return ResponseEntity.created(location).body(created);
    }

    @GetMapping("/{id}")
    WorkOrderView get(@PathVariable long id, @AuthenticationPrincipal AppUserPrincipal actor) {
        return service.get(id, actor);
    }

    @PostMapping("/{id}/assign")
    WorkOrderView assign(@PathVariable long id, @Valid @RequestBody AssignRequest request,
                         @AuthenticationPrincipal AppUserPrincipal actor) {
        return service.assign(id, request, actor);
    }

    @PostMapping("/{id}/start")
    WorkOrderView start(@PathVariable long id, @Valid @RequestBody VersionRequest request,
                        @AuthenticationPrincipal AppUserPrincipal actor) {
        return service.start(id, request, actor);
    }

    @PostMapping("/{id}/complete")
    WorkOrderView complete(@PathVariable long id, @Valid @RequestBody CompleteRequest request,
                           @AuthenticationPrincipal AppUserPrincipal actor) {
        return service.complete(id, request, actor);
    }

    @PostMapping("/{id}/verify")
    WorkOrderView verify(@PathVariable long id, @Valid @RequestBody VersionRequest request,
                         @AuthenticationPrincipal AppUserPrincipal actor) {
        return service.verify(id, request, actor);
    }

    @PostMapping("/{id}/reopen")
    WorkOrderView reopen(@PathVariable long id, @Valid @RequestBody ReasonRequest request,
                         @AuthenticationPrincipal AppUserPrincipal actor) {
        return service.reopen(id, request, actor);
    }

    @PostMapping("/{id}/cancel")
    WorkOrderView cancel(@PathVariable long id, @Valid @RequestBody ReasonRequest request,
                         @AuthenticationPrincipal AppUserPrincipal actor) {
        return service.cancel(id, request, actor);
    }
}
