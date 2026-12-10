package com.portfolio.assetops.workorder;

import com.portfolio.assetops.asset.Asset;
import com.portfolio.assetops.asset.AssetRepository;
import com.portfolio.assetops.audit.AuditAction;
import com.portfolio.assetops.audit.AuditService;
import com.portfolio.assetops.common.BusinessCalendar;
import com.portfolio.assetops.common.BusinessRuleException;
import com.portfolio.assetops.common.NotFoundException;
import com.portfolio.assetops.common.PageRequests;
import com.portfolio.assetops.security.AppUserPrincipal;
import com.portfolio.assetops.user.Role;
import com.portfolio.assetops.user.User;
import com.portfolio.assetops.user.UserRepository;
import com.portfolio.assetops.workorder.WorkOrderDtos.AssignRequest;
import com.portfolio.assetops.workorder.WorkOrderDtos.CompleteRequest;
import com.portfolio.assetops.workorder.WorkOrderDtos.CreateWorkOrderRequest;
import com.portfolio.assetops.workorder.WorkOrderDtos.EventView;
import com.portfolio.assetops.workorder.WorkOrderDtos.ReasonRequest;
import com.portfolio.assetops.workorder.WorkOrderDtos.VersionRequest;
import com.portfolio.assetops.workorder.WorkOrderDtos.WorkOrderFilter;
import com.portfolio.assetops.workorder.WorkOrderDtos.WorkOrderView;
import com.portfolio.assetops.workorder.WorkOrderEvent.Action;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Work order use cases. Authorization has two layers:
 * <ol>
 *   <li>Role, via {@code @PreAuthorize}: managers (ADMIN, SUPERVISOR) create, assign, verify,
 *       reopen and cancel; only TECHNICIANs start and complete.</li>
 *   <li>Object level, in code: a technician can see and act on <em>only</em> orders assigned to them.
 *       Any other order answers 404, exactly like a missing one, so its existence is not revealed.</li>
 * </ol>
 * Each mutating call then checks, in order: the caller's version (stale → 409), the lifecycle
 * transition (invalid → 409) and the remaining input (missing notes/reason → 400).
 */
@Service
@Transactional(readOnly = true)
public class WorkOrderService {

    public static final Set<String> SORTABLE = Set.of("dueDate", "createdAt", "updatedAt", "status");
    public static final Sort DEFAULT_SORT = Sort.by("dueDate").and(Sort.by("id"));

    private static final String MANAGERS = "hasAnyRole('ADMIN', 'SUPERVISOR')";

    private final WorkOrderRepository orders;
    private final WorkOrderEventRepository events;
    private final AssetRepository assets;
    private final UserRepository users;
    private final BusinessCalendar calendar;
    private final AuditService audit;

    public WorkOrderService(WorkOrderRepository orders, WorkOrderEventRepository events, AssetRepository assets,
                            UserRepository users, BusinessCalendar calendar, AuditService audit) {
        this.audit = audit;
        this.orders = orders;
        this.events = events;
        this.assets = assets;
        this.users = users;
        this.calendar = calendar;
    }

    public static Pageable pageable(Integer page, Integer size, String sort) {
        return PageRequests.of(page, size, sort, SORTABLE, DEFAULT_SORT);
    }

    // ---- queries --------------------------------------------------------------------------

    @PreAuthorize("isAuthenticated()")
    public Page<WorkOrderView> search(WorkOrderFilter filter, Pageable pageable, AppUserPrincipal actor) {
        WorkOrderFilter scoped = actor.hasRole(Role.TECHNICIAN) ? filter.withAssignee(actor.getId()) : filter;
        LocalDate today = calendar.today();
        return orders.findAll(WorkOrderSpecifications.matching(scoped, today), pageable)
                .map(wo -> WorkOrderView.from(wo, today, null));
    }

    @PreAuthorize("isAuthenticated()")
    public WorkOrderView get(long id, AppUserPrincipal actor) {
        WorkOrder wo = loadVisible(id, actor);
        List<EventView> history = events.findByWorkOrderIdOrderByOccurredAtAscIdAsc(id).stream()
                .map(EventView::from).toList();
        return WorkOrderView.from(wo, calendar.today(), history);
    }

    // ---- manager actions ------------------------------------------------------------------

    @Transactional
    @PreAuthorize(MANAGERS)
    public WorkOrderView create(CreateWorkOrderRequest request, AppUserPrincipal actor) {
        Asset asset = assets.findById(request.getAssetId())
                .orElseThrow(() -> new BusinessRuleException("assetId", "unknown asset"));
        if (asset.isRetired()) {
            throw new BusinessRuleException("assetId", "retired assets cannot receive new work orders");
        }
        if (request.getDueDate().isBefore(calendar.today())) {
            throw new BusinessRuleException("dueDate", "must not be in the past");
        }
        User technician = request.getAssigneeId() == null ? null : activeTechnician(request.getAssigneeId());

        User creator = users.getReferenceById(actor.getId());
        WorkOrder wo = orders.save(new WorkOrder(asset, request.getType(), request.getPriority(),
                request.getDescription(), request.getDueDate(), creator));
        record(wo, creator, Action.CREATED, null, null);
        if (technician != null) {
            wo.assign(technician);
            record(wo, creator, Action.ASSIGNED, WorkOrderStatus.OPEN, "Assigned to " + technician.getDisplayName());
        }
        orders.flush();
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("assetId", asset.getId());
        details.put("type", wo.getType());
        details.put("priority", wo.getPriority());
        if (technician != null) {
            details.put("assigneeId", technician.getId());
        }
        audit.record(AuditAction.WORK_ORDER_CREATED, wo.getId(), details);
        return WorkOrderView.from(wo, calendar.today(), null);
    }

    // ---- preventive generation (called by MaintenancePlanService) --------------------------

    /** The id of the order already generated for this plan occurrence, if any. */
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<Long> findOrderForOccurrence(long planId, LocalDate scheduledFor) {
        return orders.findIdByPlanOccurrence(planId, scheduledFor);
    }

    /**
     * Inserts the preventive order for one plan occurrence. No {@code @PreAuthorize}: the daily job
     * runs without a user. Callers must check permissions and already hold the plan's row lock
     * (MANDATORY propagation makes it impossible to call outside their transaction).
     *
     * @param actorId the user who asked for generation, or null for the scheduler
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public WorkOrderView generatePreventive(Asset asset, long planId, LocalDate scheduledFor, Priority priority,
                                            String description, Long actorId) {
        User creator = actorId == null ? null : users.getReferenceById(actorId);
        WorkOrder wo = orders.save(WorkOrder.generated(asset, planId, scheduledFor, priority, description, creator));
        record(wo, creator, Action.CREATED, null, "Generated from maintenance plan #" + planId
                + " for the occurrence on " + scheduledFor);
        audit.record(AuditAction.WORK_ORDER_GENERATED, wo.getId(),
                Map.of("planId", planId, "scheduledFor", scheduledFor.toString()));
        return WorkOrderView.from(wo, calendar.today(), null);
    }

    @Transactional
    @PreAuthorize(MANAGERS)
    public WorkOrderView assign(long id, AssignRequest request, AppUserPrincipal actor) {
        WorkOrder wo = load(id);
        checkVersion(wo, request.version());
        wo.require("assign", WorkOrderStatus.OPEN, WorkOrderStatus.ASSIGNED);
        User technician = activeTechnician(request.assigneeId());
        WorkOrderStatus from = wo.getStatus();
        wo.assign(technician);
        return saved(wo, actor, Action.ASSIGNED, from, "Assigned to " + technician.getDisplayName());
    }

    @Transactional
    @PreAuthorize(MANAGERS)
    public WorkOrderView verify(long id, VersionRequest request, AppUserPrincipal actor) {
        WorkOrder wo = load(id);
        checkVersion(wo, request.version());
        wo.verify(users.getReferenceById(actor.getId()), calendar.now());
        return saved(wo, actor, Action.VERIFIED, WorkOrderStatus.COMPLETED, null);
    }

    @Transactional
    @PreAuthorize(MANAGERS)
    public WorkOrderView reopen(long id, ReasonRequest request, AppUserPrincipal actor) {
        WorkOrder wo = load(id);
        checkVersion(wo, request.version());
        wo.require("reopen", WorkOrderStatus.COMPLETED);
        String reason = required(request.reason(), "reason");
        // The row's completion notes are cleared on reopen; keep them in the history.
        String note = reason + "\nPrevious completion notes: " + wo.getCompletionNotes();
        wo.reopen(reason);
        return saved(wo, actor, Action.REOPENED, WorkOrderStatus.COMPLETED, note);
    }

    @Transactional
    @PreAuthorize(MANAGERS)
    public WorkOrderView cancel(long id, ReasonRequest request, AppUserPrincipal actor) {
        WorkOrder wo = load(id);
        checkVersion(wo, request.version());
        wo.require("cancel", WorkOrderStatus.OPEN, WorkOrderStatus.ASSIGNED);
        String reason = required(request.reason(), "reason");
        WorkOrderStatus from = wo.getStatus();
        wo.cancel(reason);
        return saved(wo, actor, Action.CANCELLED, from, reason);
    }

    // ---- technician actions (own assignments only) ----------------------------------------

    @Transactional
    @PreAuthorize("hasRole('TECHNICIAN')")
    public WorkOrderView start(long id, VersionRequest request, AppUserPrincipal actor) {
        WorkOrder wo = loadVisible(id, actor);
        checkVersion(wo, request.version());
        wo.start(calendar.now());
        return saved(wo, actor, Action.STARTED, WorkOrderStatus.ASSIGNED, null);
    }

    @Transactional
    @PreAuthorize("hasRole('TECHNICIAN')")
    public WorkOrderView complete(long id, CompleteRequest request, AppUserPrincipal actor) {
        WorkOrder wo = loadVisible(id, actor);
        checkVersion(wo, request.version());
        wo.require("complete", WorkOrderStatus.IN_PROGRESS);
        String notes = required(request.completionNotes(), "completionNotes");
        wo.complete(notes, calendar.now());
        return saved(wo, actor, Action.COMPLETED, WorkOrderStatus.IN_PROGRESS, notes);
    }

    // ---- helpers --------------------------------------------------------------------------

    private WorkOrder load(long id) {
        return orders.findDetailedById(id).orElseThrow(() -> new NotFoundException("Work order", id));
    }

    /** Technicians only "see" orders assigned to them; anything else is indistinguishable from missing. */
    private WorkOrder loadVisible(long id, AppUserPrincipal actor) {
        WorkOrder wo = load(id);
        if (actor.hasRole(Role.TECHNICIAN) && !wo.isAssignedTo(actor.getId())) {
            throw new NotFoundException("Work order", id);
        }
        return wo;
    }

    private static void checkVersion(WorkOrder wo, long expected) {
        if (wo.getVersion() != expected) {
            throw new ObjectOptimisticLockingFailureException(WorkOrder.class, wo.getId());
        }
    }

    private User activeTechnician(long userId) {
        return users.findById(userId)
                .filter(u -> u.isEnabled() && u.getRole() == Role.TECHNICIAN)
                .orElseThrow(() -> new BusinessRuleException("assigneeId", "must be an enabled technician"));
    }

    private static String required(String value, String field) {
        if (value == null || value.isBlank()) {
            throw new BusinessRuleException(field, "is required");
        }
        return value.strip();
    }

    private WorkOrderView saved(WorkOrder wo, AppUserPrincipal actor, Action action, WorkOrderStatus from,
                                String note) {
        // Write the versioned UPDATE first. It takes the row's exclusive lock, so a concurrent writer
        // waits, then matches 0 rows and fails with 409. Inserting the event first would take a
        // shared FK lock on the parent row in every transaction, and the later lock upgrades
        // would deadlock (found by WorkOrderApiIT's concurrent-verify test).
        orders.flush();
        record(wo, users.getReferenceById(actor.getId()), action, from, note);
        Map<String, Object> details = new LinkedHashMap<>(); // ordered, so the log reads "from" then "to"
        details.put("from", from);
        details.put("to", wo.getStatus());
        audit.record(auditAction(action), wo.getId(), details);
        return WorkOrderView.from(wo, calendar.today(), null);
    }

    private static AuditAction auditAction(Action action) {
        return switch (action) {
            case CREATED -> AuditAction.WORK_ORDER_CREATED;
            case ASSIGNED -> AuditAction.WORK_ORDER_ASSIGNED;
            case STARTED -> AuditAction.WORK_ORDER_STARTED;
            case COMPLETED -> AuditAction.WORK_ORDER_COMPLETED;
            case VERIFIED -> AuditAction.WORK_ORDER_VERIFIED;
            case REOPENED -> AuditAction.WORK_ORDER_REOPENED;
            case CANCELLED -> AuditAction.WORK_ORDER_CANCELLED;
        };
    }

    private void record(WorkOrder wo, User actor, Action action, WorkOrderStatus from, String note) {
        events.save(new WorkOrderEvent(wo, actor, action, from, wo.getStatus(), note, calendar.now()));
    }
}
