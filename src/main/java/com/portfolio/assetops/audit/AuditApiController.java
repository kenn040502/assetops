package com.portfolio.assetops.audit;

import com.portfolio.assetops.audit.AuditService.AuditEventView;
import com.portfolio.assetops.audit.AuditService.AuditFilter;
import com.portfolio.assetops.common.PageResponse;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** {@code GET /api/v1/audit-events}: read-only, administrators only. No other methods exist. */
@RestController
@RequestMapping("/api/v1/audit-events")
public class AuditApiController {

    private final AuditService audit;

    public AuditApiController(AuditService audit) {
        this.audit = audit;
    }

    /** Filters: action, entityType, entityId, actorId, from, to (inclusive business dates). Newest first. */
    @GetMapping
    PageResponse<AuditEventView> list(@ModelAttribute AuditFilter filter,
                                      @RequestParam(required = false) Integer page,
                                      @RequestParam(required = false) Integer size) {
        return PageResponse.of(audit.search(filter, AuditService.pageable(page, size)));
    }
}
