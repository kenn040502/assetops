package com.portfolio.assetops.inspection;

import com.portfolio.assetops.asset.Asset;
import com.portfolio.assetops.asset.AssetRepository;
import com.portfolio.assetops.audit.AuditAction;
import com.portfolio.assetops.audit.AuditService;
import com.portfolio.assetops.common.BusinessCalendar;
import com.portfolio.assetops.common.BusinessRuleException;
import com.portfolio.assetops.common.NotFoundException;
import com.portfolio.assetops.common.PageRequests;
import com.portfolio.assetops.inspection.InspectionDtos.CorrectiveOrderRequest;
import com.portfolio.assetops.inspection.InspectionDtos.InspectionFilter;
import com.portfolio.assetops.inspection.InspectionDtos.InspectionView;
import com.portfolio.assetops.inspection.InspectionDtos.RecordInspectionRequest;
import com.portfolio.assetops.security.AppUserPrincipal;
import com.portfolio.assetops.user.UserRepository;
import com.portfolio.assetops.workorder.WorkOrderDtos.CreateWorkOrderRequest;
import com.portfolio.assetops.workorder.WorkOrderDtos.WorkOrderView;
import com.portfolio.assetops.workorder.WorkOrderService;
import com.portfolio.assetops.workorder.WorkOrderType;
import java.time.Instant;
import java.util.Map;
import java.util.Set;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Inspections. Anyone signed in may record and read them (technicians perform most inspections);
 * raising a corrective work order from a failure is a manager action, like creating any work order.
 *
 * <h2>At most one corrective order per failed inspection</h2>
 * {@link #createCorrectiveOrder} locks the inspection row ({@code SELECT … FOR UPDATE}) before
 * anything else, then checks version, outcome and the absence of a linked order, creates the work order
 * and links it in the same transaction. A concurrent or repeated request waits for the lock, then finds
 * the link (or a newer version) and gets 409. No work order is created for it.
 */
@Service
@Transactional(readOnly = true)
public class InspectionService {

    public static final Set<String> SORTABLE = Set.of("inspectedAt", "outcome", "createdAt");
    public static final Sort DEFAULT_SORT = Sort.by(Sort.Direction.DESC, "inspectedAt").and(Sort.by("id"));

    private static final String MANAGERS = "hasAnyRole('ADMIN', 'SUPERVISOR')";

    private final InspectionRepository inspections;
    private final AssetRepository assets;
    private final UserRepository users;
    private final WorkOrderService workOrders;
    private final BusinessCalendar calendar;
    private final AuditService audit;

    public InspectionService(InspectionRepository inspections, AssetRepository assets, UserRepository users,
                             WorkOrderService workOrders, BusinessCalendar calendar, AuditService audit) {
        this.audit = audit;
        this.inspections = inspections;
        this.assets = assets;
        this.users = users;
        this.workOrders = workOrders;
        this.calendar = calendar;
    }

    public static Pageable pageable(Integer page, Integer size, String sort) {
        return PageRequests.of(page, size, sort, SORTABLE, DEFAULT_SORT);
    }

    @PreAuthorize("isAuthenticated()")
    public Page<InspectionView> search(InspectionFilter filter, Pageable pageable) {
        return inspections.findAll(InspectionSpecifications.matching(filter, calendar.zone()), pageable)
                .map(InspectionView::from);
    }

    @PreAuthorize("isAuthenticated()")
    public InspectionView get(long id) {
        return InspectionView.from(inspections.findDetailedById(id)
                .orElseThrow(() -> new NotFoundException("Inspection", id)));
    }

    @Transactional
    @PreAuthorize("isAuthenticated()")
    public InspectionView record(RecordInspectionRequest request, AppUserPrincipal actor) {
        Asset asset = assets.findById(request.getAssetId())
                .orElseThrow(() -> new BusinessRuleException("assetId", "unknown asset"));
        if (asset.isRetired()) {
            throw new BusinessRuleException("assetId", "retired assets are not inspected");
        }
        Instant now = calendar.now();
        Instant inspectedAt = request.getInspectedAt() == null ? now
                : request.getInspectedAt().atZone(calendar.zone()).toInstant();
        if (inspectedAt.isAfter(now)) {
            throw new BusinessRuleException("inspectedAt", "must not be in the future");
        }
        if (request.getOutcome() == InspectionOutcome.FAIL
                && (request.getNotes() == null || request.getNotes().isBlank())) {
            throw new BusinessRuleException("notes", "are required when the inspection fails");
        }
        Inspection inspection = inspections.save(new Inspection(asset, users.getReferenceById(actor.getId()),
                inspectedAt, request.getOutcome(), request.getNotes()));
        inspections.flush();
        audit.record(AuditAction.INSPECTION_RECORDED, inspection.getId(),
                Map.of("assetId", asset.getId(), "outcome", request.getOutcome()));
        return get(inspection.getId());
    }

    /**
     * Raises the corrective work order for a failed inspection. Order of checks: missing (404),
     * stale version (409), not a failure or already corrected (409), then work order input (400).
     */
    @Transactional
    @PreAuthorize(MANAGERS)
    public WorkOrderView createCorrectiveOrder(long id, CorrectiveOrderRequest request, AppUserPrincipal actor) {
        Inspection inspection = inspections.lockById(id)
                .orElseThrow(() -> new NotFoundException("Inspection", id));
        if (inspection.getVersion() != request.getVersion()) {
            throw new ObjectOptimisticLockingFailureException(Inspection.class, id);
        }
        inspection.requireCorrectable();

        CreateWorkOrderRequest order = new CreateWorkOrderRequest();
        order.setAssetId(inspection.getAsset().getId());
        order.setType(WorkOrderType.CORRECTIVE);
        order.setPriority(request.getPriority());
        order.setDueDate(request.getDueDate());
        order.setAssigneeId(request.getAssigneeId());
        order.setDescription(request.getDescription() == null || request.getDescription().isBlank()
                ? defaultDescription(inspection) : request.getDescription());
        WorkOrderView created = workOrders.create(order, actor);

        inspection.linkCorrectiveOrder(created.id());
        inspections.flush();
        audit.record(AuditAction.CORRECTIVE_ORDER_RAISED, inspection.getId(), Map.of("workOrderId", created.id()));
        return created;
    }

    private static String defaultDescription(Inspection inspection) {
        String text = "Corrective action for failed inspection #" + inspection.getId() + ": "
                + inspection.getNotes();
        return text.length() <= 2000 ? text : text.substring(0, 2000);
    }
}
