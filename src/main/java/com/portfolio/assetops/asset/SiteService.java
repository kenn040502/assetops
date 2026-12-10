package com.portfolio.assetops.asset;

import com.portfolio.assetops.asset.AssetDtos.SiteForm;
import com.portfolio.assetops.asset.AssetDtos.SiteView;
import com.portfolio.assetops.common.ConflictException;
import java.util.List;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional(readOnly = true)
public class SiteService {

    private final SiteRepository sites;

    public SiteService(SiteRepository sites) {
        this.sites = sites;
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
        try {
            return SiteView.from(sites.saveAndFlush(new Site(code, form.getName())));
        } catch (DataIntegrityViolationException e) {
            throw new ConflictException("A site with this code already exists");
        }
    }
}
