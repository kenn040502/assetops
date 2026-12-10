package com.portfolio.assetops.asset;

import com.portfolio.assetops.asset.AssetDtos.AssetFilter;
import com.portfolio.assetops.asset.AssetDtos.AssetForm;
import com.portfolio.assetops.asset.AssetDtos.AssetPatch;
import com.portfolio.assetops.asset.AssetDtos.AssetView;
import com.portfolio.assetops.audit.AuditAction;
import com.portfolio.assetops.audit.AuditService;
import com.portfolio.assetops.common.BusinessCalendar;
import com.portfolio.assetops.common.BusinessRuleException;
import com.portfolio.assetops.common.ConflictException;
import com.portfolio.assetops.common.NotFoundException;
import com.portfolio.assetops.common.PageRequests;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The asset register. Any signed-in user may read; only administrators and supervisors may
 * create or change assets. The rules below are enforced here, whichever controller (web or API)
 * is used.
 */
@Service
@Transactional(readOnly = true)
public class AssetService {

    /** Sortable fields exposed to clients. Anything else is rejected with 400. */
    public static final Set<String> SORTABLE = Set.of("assetCode", "name", "status", "commissionedOn", "updatedAt");
    public static final Sort DEFAULT_SORT = Sort.by("assetCode").and(Sort.by("id"));

    static final String DUPLICATE_CODE = "An asset with this code already exists";

    private final AssetRepository assets;
    private final SiteRepository sites;
    private final BusinessCalendar calendar;
    private final AuditService audit;

    public AssetService(AssetRepository assets, SiteRepository sites, BusinessCalendar calendar, AuditService audit) {
        this.audit = audit;
        this.assets = assets;
        this.sites = sites;
        this.calendar = calendar;
    }

    public static Pageable pageable(Integer page, Integer size, String sort) {
        return PageRequests.of(page, size, sort, SORTABLE, DEFAULT_SORT);
    }

    @PreAuthorize("isAuthenticated()")
    public Page<AssetView> search(AssetFilter filter, Pageable pageable) {
        return assets.findAll(AssetSpecifications.matching(filter), pageable).map(AssetView::from);
    }

    /** Assets that can still receive work (everything except RETIRED), for selection lists. */
    @PreAuthorize("isAuthenticated()")
    public List<AssetView> listServiceable() {
        return assets.findByStatusNotOrderByAssetCodeAsc(AssetStatus.RETIRED).stream().map(AssetView::from).toList();
    }

    @PreAuthorize("isAuthenticated()")
    public AssetView get(long id) {
        return AssetView.from(load(id));
    }

    @Transactional
    @PreAuthorize("hasAnyRole('ADMIN', 'SUPERVISOR')")
    public AssetView create(AssetForm form) {
        String code = Asset.normalizeCode(form.getAssetCode());
        if (assets.existsByAssetCode(code)) {
            throw new ConflictException(DUPLICATE_CODE);
        }
        requireNotInFuture(form.getCommissionedOn());
        Asset asset = new Asset(site(form.getSiteId()), code, form.getName(), form.getCategory(),
                form.getCriticality(), form.getCommissionedOn());
        try {
            assets.saveAndFlush(asset);
        } catch (DataIntegrityViolationException e) {
            // Two concurrent creates both passed the exists-check; the unique key decided the winner.
            throw new ConflictException(DUPLICATE_CODE);
        }
        audit.record(AuditAction.ASSET_CREATED, asset.getId(), Map.of("assetCode", code));
        return AssetView.from(asset);
    }

    @Transactional
    @PreAuthorize("hasAnyRole('ADMIN', 'SUPERVISOR')")
    public AssetView update(long id, AssetPatch patch) {
        Asset asset = load(id);
        if (asset.getVersion() != patch.version()) {
            throw new ObjectOptimisticLockingFailureException(Asset.class, id);
        }
        if (asset.isRetired()) {
            throw new ConflictException("Retired assets cannot be modified");
        }
        List<String> changed = new ArrayList<>();
        if (patch.name() != null) {
            changed.add("name");
            if (patch.name().isBlank()) {
                throw new BusinessRuleException("name", "must not be blank");
            }
            asset.rename(patch.name());
        }
        if (patch.siteId() != null) {
            changed.add("siteId");
            asset.moveTo(site(patch.siteId()));
        }
        if (patch.category() != null) {
            changed.add("category");
        }
        if (patch.criticality() != null) {
            changed.add("criticality");
        }
        if (patch.category() != null || patch.criticality() != null) {
            asset.classify(
                    patch.category() != null ? patch.category() : asset.getCategory(),
                    patch.criticality() != null ? patch.criticality() : asset.getCriticality());
        }
        if (patch.commissionedOn() != null) {
            changed.add("commissionedOn");
            requireNotInFuture(patch.commissionedOn());
            asset.setCommissionedOn(patch.commissionedOn());
        }
        if (patch.status() != null) {
            changed.add("status");
            asset.changeStatus(patch.status());
        }
        assets.flush(); // surfaces optimistic-lock conflicts inside this transaction
        if (asset.isRetired()) {
            audit.record(AuditAction.ASSET_RETIRED, asset.getId(), Map.of("assetCode", asset.getAssetCode()));
        } else if (!changed.isEmpty()) {
            audit.record(AuditAction.ASSET_UPDATED, asset.getId(), Map.of("changed", changed));
        }
        return AssetView.from(asset);
    }

    /** Retirement replaces deletion; it is terminal. */
    @Transactional
    @PreAuthorize("hasAnyRole('ADMIN', 'SUPERVISOR')")
    public AssetView retire(long id, long expectedVersion) {
        return update(id, new AssetPatch(null, null, null, null, AssetStatus.RETIRED, null, expectedVersion));
    }

    private Asset load(long id) {
        return assets.findWithSiteById(id).orElseThrow(() -> new NotFoundException("Asset", id));
    }

    private Site site(Long siteId) {
        // An unknown site in a request body is a client input error (400), not a missing resource (404).
        return sites.findById(siteId).orElseThrow(() -> new BusinessRuleException("siteId", "unknown site"));
    }

    private void requireNotInFuture(LocalDate commissionedOn) {
        if (commissionedOn != null && commissionedOn.isAfter(calendar.today())) {
            throw new BusinessRuleException("commissionedOn", "must not be in the future");
        }
    }
}
