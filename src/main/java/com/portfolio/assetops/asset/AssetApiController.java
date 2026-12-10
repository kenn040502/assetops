package com.portfolio.assetops.asset;

import com.portfolio.assetops.asset.AssetDtos.AssetFilter;
import com.portfolio.assetops.asset.AssetDtos.AssetForm;
import com.portfolio.assetops.asset.AssetDtos.AssetPatch;
import com.portfolio.assetops.asset.AssetDtos.AssetView;
import com.portfolio.assetops.common.PageResponse;
import jakarta.validation.Valid;
import java.net.URI;
import org.springframework.http.ResponseEntity;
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

/**
 * {@code /api/v1/assets}. Reads: any authenticated user. Writes: ADMIN or SUPERVISOR
 * (enforced in {@link AssetService}). There is no DELETE: assets are retired with
 * {@code PATCH {"status":"RETIRED","version":n}}.
 */
@RestController
@RequestMapping("/api/v1/assets")
public class AssetApiController {

    private final AssetService assetService;

    public AssetApiController(AssetService assetService) {
        this.assetService = assetService;
    }

    /** Filters: q (code/name contains), siteId, category, criticality, status. Paging: page, size (≤100), sort. */
    @GetMapping
    PageResponse<AssetView> list(@ModelAttribute AssetFilter filter,
                                 @RequestParam(required = false) Integer page,
                                 @RequestParam(required = false) Integer size,
                                 @RequestParam(required = false) String sort) {
        return PageResponse.of(assetService.search(filter, AssetService.pageable(page, size, sort)));
    }

    @GetMapping("/{id}")
    AssetView get(@PathVariable long id) {
        return assetService.get(id);
    }

    @PostMapping
    ResponseEntity<AssetView> create(@Valid @RequestBody AssetForm form) {
        AssetView created = assetService.create(form);
        URI location = ServletUriComponentsBuilder.fromCurrentRequest().path("/{id}")
                .buildAndExpand(created.id()).toUri();
        return ResponseEntity.created(location).body(created);
    }

    @PatchMapping("/{id}")
    AssetView update(@PathVariable long id, @Valid @RequestBody AssetPatch patch) {
        return assetService.update(id, patch);
    }
}
