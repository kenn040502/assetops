package com.portfolio.assetops.maintenance;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

/**
 * Daily preventive work order generation, in the business timezone. Disabled with
 * {@code assetops.maintenance.scheduler-enabled=false} (tests, or instances that should not run jobs).
 * Running it on several instances is safe, because generation is idempotent; see {@link MaintenancePlanService}.
 */
@Configuration
@EnableScheduling
@ConditionalOnProperty(prefix = "assetops.maintenance", name = "scheduler-enabled", havingValue = "true",
        matchIfMissing = true)
public class MaintenanceScheduler {

    private final MaintenancePlanService service;

    public MaintenanceScheduler(MaintenancePlanService service) {
        this.service = service;
    }

    @Scheduled(cron = "${assetops.maintenance.cron:0 15 0 * * *}", zone = "${assetops.business-timezone:Asia/Kuching}")
    public void generateDueWorkOrders() {
        service.generateAllDue();
    }
}
