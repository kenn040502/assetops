package com.portfolio.assetops.asset;

import com.portfolio.assetops.asset.AssetDtos.SiteForm;
import com.portfolio.assetops.asset.AssetDtos.SiteView;
import com.portfolio.assetops.audit.AuditAction;
import com.portfolio.assetops.audit.AuditService;
import com.portfolio.assetops.common.ConflictException;
import java.util.List;
import java.util.Map;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional(readOnly = true)
public class SiteService {

    private final SiteRepository sites;
    private final AuditService audit;

    public SiteService(SiteRepository sites, AuditService audit) {
        this.sites = sites;
        this.audit = audit;
    }

    /** All sites, used for filters and drop-downs. */
    @PreAuthorize("isAuthenticated()")
    public List<SiteView> listAll() {
        return sites.findAllByOrderByCodeAsc().stream().map(SiteView::from).toList();
    }

    @Transactional
    @PreAuthorize("hasAnyRole('ADMIN', 'SUPERVISOR')")
    public SiteView create(SiteForm form) {
        String code = Site.normalizeCode(form.getCode());
        if (sites.existsByCode(code)) {
            throw new ConflictException("A site with this code already exists");
        }
        Site site;
        try {
            site = sites.saveAndFlush(new Site(code, form.getName()));
        } catch (DataIntegrityViolationException e) {
            throw new ConflictException("A site with this code already exists");
        }
        audit.record(AuditAction.SITE_CREATED, site.getId(), Map.of("code", code));
        return SiteView.from(site);
    }
}
