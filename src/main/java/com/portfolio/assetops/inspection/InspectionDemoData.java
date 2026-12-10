package com.portfolio.assetops.inspection;

import com.portfolio.assetops.asset.AssetRepository;
import com.portfolio.assetops.common.BusinessCalendar;
import com.portfolio.assetops.user.User;
import com.portfolio.assetops.user.UserRepository;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Fictional inspection history over the last few weeks, including two failures that still need a
 * corrective work order. Demo profile only; runs once.
 */
@Component
@Profile("demo")
@Order(5)
public class InspectionDemoData implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(InspectionDemoData.class);

    private final InspectionRepository inspections;
    private final AssetRepository assets;
    private final UserRepository users;
    private final BusinessCalendar calendar;

    public InspectionDemoData(InspectionRepository inspections, AssetRepository assets, UserRepository users,
                              BusinessCalendar calendar) {
        this.inspections = inspections;
        this.assets = assets;
        this.users = users;
        this.calendar = calendar;
    }

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        if (inspections.count() > 0) {
            log.info("Demo inspections: already present, skipping");
            return;
        }
        User tech1 = users.findByEmail("tech1@assetops.test").orElse(null);
        User tech2 = users.findByEmail("tech2@assetops.test").orElse(null);
        if (tech1 == null || tech2 == null) {
            log.info("Demo inspections: demo users missing, skipping");
            return;
        }
        Instant now = calendar.now().truncatedTo(ChronoUnit.MINUTES);
        int created = 0;
        created += record("NBK-P-101", tech1, now.minus(20, ChronoUnit.DAYS), InspectionOutcome.PASS,
                "Vibration 2.4 mm/s overall, within limits.");
        created += record("NBK-P-102", tech1, now.minus(12, ChronoUnit.DAYS), InspectionOutcome.FAIL,
                "Coupling guard loose; one fixing bolt missing.");
        created += record("NBK-HX-401", tech2, now.minus(9, ChronoUnit.DAYS), InspectionOutcome.NOT_APPLICABLE,
                "Exchanger out of service and isolated; inspection deferred.");
        created += record("EFC-C-502", tech2, now.minus(5, ChronoUnit.DAYS), InspectionOutcome.PASS, null);
        created += record("RSP-V-120", tech2, now.minus(2, ChronoUnit.DAYS), InspectionOutcome.FAIL,
                "Weeping at gland packing; approx. 5 drops per minute.");
        created += record("EFC-G-520", tech1, now.minus(1, ChronoUnit.DAYS), InspectionOutcome.PASS,
                "Enclosure ventilation and fire detection checked.");
        log.info("Demo inspections: {} created", created);
    }

    private int record(String assetCode, User inspector, Instant at, InspectionOutcome outcome, String notes) {
        return assets.findByAssetCode(assetCode).map(asset -> {
            inspections.save(new Inspection(asset, inspector, at, outcome, notes));
            return 1;
        }).orElse(0);
    }
}
