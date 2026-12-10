package com.portfolio.assetops.audit;

import static com.portfolio.assetops.common.LenientParams.toDate;
import static com.portfolio.assetops.common.LenientParams.toEnum;
import static com.portfolio.assetops.common.LenientParams.toLong;

import com.portfolio.assetops.audit.AuditAction.EntityType;
import com.portfolio.assetops.audit.AuditService.AuditFilter;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.util.UriComponentsBuilder;

/** Read-only audit log for administrators. There is deliberately no edit or delete route. */
@Controller
public class AuditWebController {

    private final AuditService audit;

    public AuditWebController(AuditService audit) {
        this.audit = audit;
    }

    @GetMapping("/admin/audit")
    String list(@RequestParam(required = false) String action,
                @RequestParam(required = false) String entityType,
                @RequestParam(required = false) String entityId,
                @RequestParam(required = false) String actorId,
                @RequestParam(required = false) String from,
                @RequestParam(required = false) String to,
                @RequestParam(required = false) Integer page,
                Model model) {
        AuditFilter filter = new AuditFilter(toEnum(AuditAction.class, action), toEnum(EntityType.class, entityType),
                toLong(entityId), toLong(actorId), toDate(from), toDate(to));
        model.addAttribute("filter", filter);
        model.addAttribute("results", audit.search(filter, AuditService.pageable(page, 50)));
        model.addAttribute("actions", AuditAction.values());
        model.addAttribute("entityTypes", EntityType.values());
        model.addAttribute("pageBase", pageBase(filter));
        return "admin/audit";
    }

    private static String pageBase(AuditFilter f) {
        UriComponentsBuilder b = UriComponentsBuilder.fromPath("/admin/audit");
        if (f.action() != null) {
            b.queryParam("action", f.action());
        }
        if (f.entityType() != null) {
            b.queryParam("entityType", f.entityType());
        }
        if (f.entityId() != null) {
            b.queryParam("entityId", f.entityId());
        }
        if (f.actorId() != null) {
            b.queryParam("actorId", f.actorId());
        }
        if (f.from() != null) {
            b.queryParam("from", f.from());
        }
        if (f.to() != null) {
            b.queryParam("to", f.to());
        }
        return b.build().encode().toUriString();
    }
}
