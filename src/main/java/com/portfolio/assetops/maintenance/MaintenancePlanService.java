package com.portfolio.assetops.maintenance;

import com.portfolio.assetops.asset.Asset;
import com.portfolio.assetops.asset.AssetRepository;
import com.portfolio.assetops.audit.AuditAction;
import com.portfolio.assetops.audit.AuditService;
import com.portfolio.assetops.common.BusinessCalendar;
import com.portfolio.assetops.common.BusinessRuleException;
import com.portfolio.assetops.common.ConflictException;
import com.portfolio.assetops.common.NotFoundException;
import com.portfolio.assetops.common.PageRequests;
import com.portfolio.assetops.config.AssetOpsProperties;
import com.portfolio.assetops.maintenance.MaintenanceDtos.GenerationResult;
import com.portfolio.assetops.maintenance.MaintenanceDtos.Occurrence;
import com.portfolio.assetops.maintenance.MaintenanceDtos.PlanFilter;
import com.portfolio.assetops.maintenance.MaintenanceDtos.PlanForm;
import com.portfolio.assetops.maintenance.MaintenanceDtos.PlanPatch;
import com.portfolio.assetops.maintenance.MaintenanceDtos.PlanView;
import com.portfolio.assetops.security.AppUserPrincipal;
import com.portfolio.assetops.user.UserRepository;
import com.portfolio.assetops.workorder.WorkOrderService;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Maintenance plans and preventive work order generation.
 *
 * <h2>Generation is idempotent</h2>
 * Each occurrence is generated in its own transaction:
 * <ol>
 *   <li>lock the plan row ({@code SELECT … FOR UPDATE}); a concurrent generator for the same plan
 *       waits here;</li>
 *   <li>if {@code nextDueDate} is inside the horizon, insert the work order for that occurrence, unless
 *       one already exists for (plan, date);</li>
 *   <li>advance {@code nextDueDate} by the interval and commit.</li>
 * </ol>
 * The plan advances only after the insert succeeded, in the same commit. The waiting generator then
 * reads the advanced date, so the same occurrence cannot be generated twice. The unique key
 * {@code (plan_id, scheduled_for)} is the final guarantee if anything bypasses the lock. Missed
 * occurrences are caught up oldest first, at most {@code maxOccurrencesPerRun} per plan per run.
 */
@Service
@Transactional(readOnly = true)
public class MaintenancePlanService {

    public static final Set<String> SORTABLE = Set.of("nextDueDate", "title", "intervalDays", "updatedAt");
    public static final Sort DEFAULT_SORT = Sort.by("nextDueDate").and(Sort.by("id"));

    private static final Logger log = LoggerFactory.getLogger(MaintenancePlanService.class);
    private static final String MANAGERS = "hasAnyRole('ADMIN', 'SUPERVISOR')";

    private final MaintenancePlanRepository plans;
    private final AssetRepository assets;
    private final UserRepository users;
    private final WorkOrderService workOrders;
    private final BusinessCalendar calendar;
    private final AssetOpsProperties.Maintenance settings;
    private final TransactionTemplate newTransaction;
    private final AuditService audit;

    public MaintenancePlanService(MaintenancePlanRepository plans, AssetRepository assets, UserRepository users,
                                  WorkOrderService workOrders, BusinessCalendar calendar,
                                  AssetOpsProperties properties, PlatformTransactionManager transactionManager,
                                  AuditService audit) {
        this.audit = audit;
        this.plans = plans;
        this.assets = assets;
        this.users = users;
        this.workOrders = workOrders;
        this.calendar = calendar;
        this.settings = properties.maintenance();
        this.newTransaction = new TransactionTemplate(transactionManager);
        this.newTransaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    public static Pageable pageable(Integer page, Integer size, String sort) {
        return PageRequests.of(page, size, sort, SORTABLE, DEFAULT_SORT);
    }

    /** Last date whose occurrence is generated today. */
    public LocalDate horizonEnd() {
        return calendar.today().plusDays(settings.horizonDays());
    }

    // ---- queries --------------------------------------------------------------------------

    @PreAuthorize("isAuthenticated()")
    public Page<PlanView> search(PlanFilter filter, Pageable pageable) {
        LocalDate horizon = horizonEnd();
        return plans.findAll(MaintenancePlanSpecifications.matching(filter), pageable)
                .map(p -> PlanView.from(p, horizon));
    }

    @PreAuthorize("isAuthenticated()")
    public PlanView get(long id) {
        return PlanView.from(load(id), horizonEnd());
    }

    // ---- create and update ----------------------------------------------------------------

    @Transactional
    @PreAuthorize(MANAGERS)
    public PlanView create(PlanForm form, AppUserPrincipal actor) {
        Asset asset = assets.findById(form.getAssetId())
                .orElseThrow(() -> new BusinessRuleException("assetId", "unknown asset"));
        if (asset.isRetired()) {
            throw new BusinessRuleException("assetId", "retired assets cannot have maintenance plans");
        }
        requireNotPast(form.getNextDueDate());
        MaintenancePlan plan = plans.save(new MaintenancePlan(asset, form.getTitle(), form.getInstructions(),
                form.getIntervalDays(), form.getNextDueDate(), form.getPriority(),
                users.getReferenceById(actor.getId())));
        plans.flush();
        audit.record(AuditAction.PLAN_CREATED, plan.getId(),
                Map.of("assetId", asset.getId(), "intervalDays", plan.getIntervalDays()));
        return PlanView.from(plan, horizonEnd());
    }

    @Transactional
    @PreAuthorize(MANAGERS)
    public PlanView update(long id, PlanPatch patch) {
        MaintenancePlan plan = load(id);
        if (plan.getVersion() != patch.version()) {
            throw new ObjectOptimisticLockingFailureException(MaintenancePlan.class, id);
        }
        if (patch.title() != null && patch.title().isBlank()) {
            throw new BusinessRuleException("title", "must not be blank");
        }
        LocalDate nextDue = patch.nextDueDate() == null ? plan.getNextDueDate() : patch.nextDueDate();
        if (patch.nextDueDate() != null && !patch.nextDueDate().equals(plan.getNextDueDate())) {
            requireNotPast(patch.nextDueDate());
        }
        boolean active = patch.active() == null ? plan.isActive() : patch.active();
        if (active && !plan.isActive() && plan.getAsset().isRetired()) {
            throw new BusinessRuleException("active", "plans of retired assets cannot be reactivated");
        }
        plan.update(
                patch.title() == null ? plan.getTitle() : patch.title(),
                patch.instructions() == null ? plan.getInstructions() : patch.instructions(),
                patch.intervalDays() == null ? plan.getIntervalDays() : patch.intervalDays(),
                nextDue,
                patch.priority() == null ? plan.getPriority() : patch.priority(),
                active);
        plans.flush();
        audit.record(AuditAction.PLAN_UPDATED, plan.getId(), Map.of("intervalDays", plan.getIntervalDays(),
                "nextDueDate", plan.getNextDueDate().toString(), "active", plan.isActive()));
        return PlanView.from(plan, horizonEnd());
    }

    // ---- generation -----------------------------------------------------------------------

    /**
     * Manual "generate now" for one plan. Runs outside any surrounding transaction so that each
     * occurrence commits on its own. An inactive plan, or one whose asset is retired, is a 409.
     */
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    @PreAuthorize(MANAGERS)
    public GenerationResult generate(long id, AppUserPrincipal actor) {
        return run(id, actor.getId(), true);
    }

    /**
     * The daily job: every active plan with an occurrence inside the horizon. One failing plan is
     * logged and does not stop the others. Safe to run on several instances at once: the plan lock
     * makes concurrent runs take turns, and the second finds nothing left to do.
     *
     * @return number of work orders created
     */
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public int generateAllDue() {
        List<Long> due = plans.findDueIds(horizonEnd());
        int created = 0;
        int failed = 0;
        for (Long id : due) {
            try {
                created += (int) run(id, null, false).createdCount();
            } catch (RuntimeException e) {
                failed++;
                log.warn("Maintenance generation failed for plan {}", id, e);
            }
        }
        log.info("Maintenance generation: {} plan(s) due, {} work order(s) created, {} failure(s)",
                due.size(), created, failed);
        return created;
    }

    private GenerationResult run(long planId, Long actorId, boolean strict) {
        LocalDate horizon = horizonEnd();
        List<Occurrence> handled = new ArrayList<>();
        for (int i = 0; i < settings.maxOccurrencesPerRun(); i++) {
            boolean failIfNotGeneratable = strict && i == 0;
            Step step = newTransaction.execute(tx -> generateNext(planId, actorId, horizon, failIfNotGeneratable));
            if (step.occurrence() == null) {
                return new GenerationResult(planId, handled, step.nextDueDate(), false);
            }
            handled.add(step.occurrence());
            if (step.nextDueDate().isAfter(horizon)) {
                return new GenerationResult(planId, handled, step.nextDueDate(), false);
            }
        }
        LocalDate next = newTransaction.execute(tx -> load(planId).getNextDueDate());
        return new GenerationResult(planId, handled, next, true);
    }

    /** One occurrence, in the caller's (new) transaction. */
    private Step generateNext(long planId, Long actorId, LocalDate horizon, boolean failIfNotGeneratable) {
        MaintenancePlan plan = plans.lockById(planId)
                .orElseThrow(() -> new NotFoundException("Maintenance plan", planId));
        String blocked = !plan.isActive() ? "Inactive plans do not generate work orders"
                : plan.getAsset().isRetired() ? "The plan's asset is retired" : null;
        if (blocked != null) {
            if (failIfNotGeneratable) {
                throw new ConflictException(blocked);
            }
            return new Step(null, plan.getNextDueDate());
        }
        LocalDate occurrence = plan.getNextDueDate();
        if (occurrence.isAfter(horizon)) {
            return new Step(null, occurrence);
        }
        Occurrence result = workOrders.findOrderForOccurrence(planId, occurrence)
                .map(existing -> new Occurrence(occurrence, existing, false))
                .orElseGet(() -> new Occurrence(occurrence, workOrders.generatePreventive(plan.getAsset(), planId,
                        occurrence, plan.getPriority(), plan.workOrderDescription(), actorId).id(), true));
        plan.advance();
        plans.flush();
        return new Step(result, plan.getNextDueDate());
    }

    private record Step(Occurrence occurrence, LocalDate nextDueDate) {
    }

    // ---- helpers --------------------------------------------------------------------------

    private MaintenancePlan load(long id) {
        return plans.findDetailedById(id)
                .orElseThrow(() -> new NotFoundException("Maintenance plan", id));
    }

    private void requireNotPast(LocalDate date) {
        if (date.isBefore(calendar.today())) {
            throw new BusinessRuleException("nextDueDate", "must not be in the past");
        }
    }
}
