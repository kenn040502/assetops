package com.portfolio.assetops.maintenance;

import com.portfolio.assetops.common.PageResponse;
import com.portfolio.assetops.maintenance.MaintenanceDtos.GenerationResult;
import com.portfolio.assetops.maintenance.MaintenanceDtos.PlanFilter;
import com.portfolio.assetops.maintenance.MaintenanceDtos.PlanForm;
import com.portfolio.assetops.maintenance.MaintenanceDtos.PlanPatch;
import com.portfolio.assetops.maintenance.MaintenanceDtos.PlanView;
import com.portfolio.assetops.security.AppUserPrincipal;
import jakarta.validation.Valid;
import java.net.URI;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;

/** {@code /api/v1/maintenance-plans}. Anyone signed in may read; managers create, edit and generate. */
@RestController
@RequestMapping("/api/v1/maintenance-plans")
public class MaintenancePlanApiController {

    private final MaintenancePlanService service;

    public MaintenancePlanApiController(MaintenancePlanService service) {
        this.service = service;
    }

    /** Filters: assetId, siteId, active, dueBefore (ISO date). */
    @GetMapping
    PageResponse<PlanView> list(@ModelAttribute PlanFilter filter,
                                @RequestParam(required = false) Integer page,
                                @RequestParam(required = false) Integer size,
                                @RequestParam(required = false) String sort) {
        return PageResponse.of(service.search(filter, MaintenancePlanService.pageable(page, size, sort)));
    }

    @PostMapping
    ResponseEntity<PlanView> create(@Valid @RequestBody PlanForm form, @AuthenticationPrincipal AppUserPrincipal actor) {
        PlanView created = service.create(form, actor);
        URI location = ServletUriComponentsBuilder.fromCurrentRequest().path("/{id}")
                .buildAndExpand(created.id()).toUri();
        return ResponseEntity.created(location).body(created);
    }

    @GetMapping("/{id}")
    PlanView get(@PathVariable long id) {
        return service.get(id);
    }

    @PatchMapping("/{id}")
    PlanView update(@PathVariable long id, @Valid @RequestBody PlanPatch patch) {
        return service.update(id, patch);
    }

    /**
     * Generates every occurrence due inside the horizon (up to the catch-up limit). Calling it again,
     * or concurrently, creates nothing more for the same occurrences.
     */
    @PostMapping("/{id}/generate")
    GenerationResult generate(@PathVariable long id, @AuthenticationPrincipal AppUserPrincipal actor) {
        return service.generate(id, actor);
    }
}
