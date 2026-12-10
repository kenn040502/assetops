package com.portfolio.assetops.workorder;

import com.portfolio.assetops.asset.Asset;
import com.portfolio.assetops.asset.AssetRepository;
import com.portfolio.assetops.common.BusinessCalendar;
import com.portfolio.assetops.user.User;
import com.portfolio.assetops.user.UserRepository;
import com.portfolio.assetops.workorder.WorkOrderEvent.Action;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Fictional work orders in every lifecycle state (including overdue ones), relative to the current
 * business date. Demo profile only; runs once, when no work orders exist.
 */
@Component
@Profile("demo")
@Order(3)
public class WorkOrderDemoData implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(WorkOrderDemoData.class);

    private final WorkOrderRepository orders;
    private final WorkOrderEventRepository events;
    private final AssetRepository assets;
    private final UserRepository users;
    private final BusinessCalendar calendar;

    public WorkOrderDemoData(WorkOrderRepository orders, WorkOrderEventRepository events, AssetRepository assets,
                             UserRepository users, BusinessCalendar calendar) {
        this.orders = orders;
        this.events = events;
        this.assets = assets;
        this.users = users;
        this.calendar = calendar;
    }

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        if (orders.count() > 0) {
            log.info("Demo work orders: already present, skipping");
            return;
        }
        Optional<User> supervisor = users.findByEmail("supervisor@assetops.test");
        Optional<User> tech1 = users.findByEmail("tech1@assetops.test");
        Optional<User> tech2 = users.findByEmail("tech2@assetops.test");
        if (supervisor.isEmpty() || tech1.isEmpty() || tech2.isEmpty() || assets.count() == 0) {
            log.info("Demo work orders: demo users or assets missing, skipping");
            return;
        }
        User sup = supervisor.get();
        LocalDate today = calendar.today();
        Instant now = calendar.now();
        int created = 0;

        // Assigned, due soon.
        created += seed("NBK-P-101", WorkOrderType.CORRECTIVE, Priority.HIGH,
                "Abnormal vibration on drive-end bearing; inspect and check alignment.", today.plusDays(3), sup,
                wo -> assign(wo, tech1.get(), sup, now));
        // In progress and overdue.
        created += seed("EFC-C-501", WorkOrderType.PREVENTIVE, Priority.MEDIUM,
                "Quarterly lube oil sample and filter differential pressure check.", today.minusDays(2), sup,
                wo -> {
                    assign(wo, tech1.get(), sup, now);
                    wo.start(now);
                    event(wo, tech1.get(), Action.STARTED, WorkOrderStatus.ASSIGNED, null, now);
                });
        // Open, unassigned and overdue.
        created += seed("RSP-P-110", WorkOrderType.CORRECTIVE, Priority.URGENT,
                "Mechanical seal leaking at approx. 10 drops per minute.", today.minusDays(1), sup, wo -> { });
        // Completed, awaiting verification.
        created += seed("NBK-G-201", WorkOrderType.PREVENTIVE, Priority.LOW,
                "Monthly off-load run and battery check.", today.plusDays(1), sup,
                wo -> {
                    assign(wo, tech2.get(), sup, now);
                    wo.start(now);
                    event(wo, tech2.get(), Action.STARTED, WorkOrderStatus.ASSIGNED, null, now);
                    String notes = "Ran 30 min off-load. Battery 12.7 V. No alarms.";
                    wo.complete(notes, now);
                    event(wo, tech2.get(), Action.COMPLETED, WorkOrderStatus.IN_PROGRESS, notes, now);
                });
        // Verified.
        created += seed("EFC-PT-510", WorkOrderType.CORRECTIVE, Priority.MEDIUM,
                "Reading drifts +0.3 bar against reference gauge; recalibrate.", today.minusDays(5), sup,
                wo -> {
                    // Every step is stamped "now": created_at comes from JPA auditing, so backdating only
                    // the later steps would show work completed before the order existed.
                    assign(wo, tech2.get(), sup, now);
                    wo.start(now);
                    event(wo, tech2.get(), Action.STARTED, WorkOrderStatus.ASSIGNED, null, now);
                    String notes = "Recalibrated against reference; drift within 0.05 bar.";
                    wo.complete(notes, now);
                    event(wo, tech2.get(), Action.COMPLETED, WorkOrderStatus.IN_PROGRESS, notes, now);
                    wo.verify(sup, now);
                    event(wo, sup, Action.VERIFIED, WorkOrderStatus.COMPLETED, null, now);
                });
        // Cancelled.
        created += seed("RSP-V-120", WorkOrderType.CORRECTIVE, Priority.LOW,
                "Valve reported stiff during operation.", today.plusDays(7), sup,
                wo -> {
                    String reason = "Duplicate of an existing report; valve operates normally.";
                    wo.cancel(reason);
                    event(wo, sup, Action.CANCELLED, WorkOrderStatus.OPEN, reason, now);
                });
        log.info("Demo work orders: {} created", created);
    }

    private int seed(String assetCode, WorkOrderType type, Priority priority, String description, LocalDate due,
                     User creator, java.util.function.Consumer<WorkOrder> lifecycle) {
        Optional<Asset> asset = assets.findAll().stream().filter(a -> a.getAssetCode().equals(assetCode)).findFirst();
        if (asset.isEmpty()) {
            return 0;
        }
        WorkOrder wo = orders.save(new WorkOrder(asset.get(), type, priority, description, due, creator));
        event(wo, creator, Action.CREATED, null, null, calendar.now());
        lifecycle.accept(wo);
        return 1;
    }

    private void assign(WorkOrder wo, User technician, User by, Instant at) {
        wo.assign(technician);
        event(wo, by, Action.ASSIGNED, WorkOrderStatus.OPEN, "Assigned to " + technician.getDisplayName(), at);
    }

    private void event(WorkOrder wo, User actor, Action action, WorkOrderStatus from, String note, Instant at) {
        events.save(new WorkOrderEvent(wo, actor, action, from, wo.getStatus(), note, at));
    }
}
