package com.portfolio.assetops.maintenance;

import com.portfolio.assetops.asset.AssetRepository;
import com.portfolio.assetops.common.BusinessCalendar;
import com.portfolio.assetops.user.User;
import com.portfolio.assetops.user.UserRepository;
import com.portfolio.assetops.workorder.Priority;
import java.time.LocalDate;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Fictional maintenance plans, relative to the current business date: some due inside the generation
 * horizon (so "Generate" has something to do), some later, one inactive. Demo profile only; runs once.
 * No work orders are generated here: the nightly job or the Generate button does that.
 */
@Component
@Profile("demo")
@Order(4)
public class MaintenanceDemoData implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(MaintenanceDemoData.class);

    private final MaintenancePlanRepository plans;
    private final AssetRepository assets;
    private final UserRepository users;
    private final BusinessCalendar calendar;

    public MaintenanceDemoData(MaintenancePlanRepository plans, AssetRepository assets, UserRepository users,
                               BusinessCalendar calendar) {
        this.plans = plans;
        this.assets = assets;
        this.users = users;
        this.calendar = calendar;
    }

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        if (plans.count() > 0) {
            log.info("Demo maintenance plans: already present, skipping");
            return;
        }
        User supervisor = users.findByEmail("supervisor@assetops.test").orElse(null);
        if (supervisor == null) {
            log.info("Demo maintenance plans: demo users missing, skipping");
            return;
        }
        LocalDate today = calendar.today();
        int created = 0;
        created += plan("NBK-P-101", "Monthly vibration survey",
                "Record overall velocity at DE and NDE bearings; compare with baseline.", 30, today.plusDays(2),
                Priority.MEDIUM, true, supervisor);
        created += plan("NBK-G-201", "Weekly off-load test run",
                "Run 30 minutes off-load; check battery voltage, coolant and fuel levels.", 7, today.plusDays(1),
                Priority.HIGH, true, supervisor);
        created += plan("EFC-C-501", "Quarterly lube oil analysis",
                "Take an oil sample for laboratory analysis and check filter differential pressure.", 90,
                today.plusDays(5), Priority.MEDIUM, true, supervisor);
        created += plan("EFC-PT-510", "Annual calibration check", null, 365, today.plusDays(120),
                Priority.LOW, true, supervisor);
        created += plan("RSP-P-110", "Seal flush line inspection", null, 14, today.plusDays(10),
                Priority.LOW, false, supervisor);
        log.info("Demo maintenance plans: {} created", created);
    }

    private int plan(String assetCode, String title, String instructions, int interval, LocalDate next,
                     Priority priority, boolean active, User creator) {
        return assets.findByAssetCode(assetCode).map(asset -> {
            MaintenancePlan plan = new MaintenancePlan(asset, title, instructions, interval, next, priority, creator);
            if (!active) {
                plan.update(title, instructions, interval, next, priority, false);
            }
            plans.save(plan);
            return 1;
        }).orElse(0);
    }
}
