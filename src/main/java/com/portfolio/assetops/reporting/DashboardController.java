package com.portfolio.assetops.reporting;

import static com.portfolio.assetops.common.LenientParams.toDate;
import static com.portfolio.assetops.common.LenientParams.toLong;

import com.portfolio.assetops.asset.SiteService;
import com.portfolio.assetops.common.BusinessCalendar;
import com.portfolio.assetops.common.BusinessRuleException;
import com.portfolio.assetops.inspection.InspectionDtos.InspectionFilter;
import com.portfolio.assetops.inspection.InspectionService;
import com.portfolio.assetops.maintenance.MaintenanceDtos.PlanFilter;
import com.portfolio.assetops.maintenance.MaintenancePlanService;
import com.portfolio.assetops.reporting.ReportDtos.Summary;
import com.portfolio.assetops.security.AppUserPrincipal;
import com.portfolio.assetops.user.Role;
import com.portfolio.assetops.workorder.WorkOrderDtos.WorkOrderFilter;
import com.portfolio.assetops.workorder.WorkOrderService;
import java.time.LocalDate;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;

/**
 * Landing page. Managers get the operational summary (filterable by site and period) with short
 * lists of what needs attention. Technicians get their own figures and the head of their queue.
 * Every number links to the list that it counts. The period's daily trend is rendered as a table,
 * which {@code /js/dashboard-trend.js} turns into a D3 chart when JavaScript is available.
 */
@Controller
public class DashboardController {

    private static final int LIST_SIZE = 5;

    private final ReportService reports;
    private final WorkOrderService workOrders;
    private final MaintenancePlanService plans;
    private final InspectionService inspections;
    private final SiteService sites;
    private final BusinessCalendar calendar;

    public DashboardController(ReportService reports, WorkOrderService workOrders, MaintenancePlanService plans,
                               InspectionService inspections, SiteService sites, BusinessCalendar calendar) {
        this.reports = reports;
        this.workOrders = workOrders;
        this.plans = plans;
        this.inspections = inspections;
        this.sites = sites;
        this.calendar = calendar;
    }

    @GetMapping("/")
    String dashboard(@RequestParam(required = false) String siteId,
                     @RequestParam(required = false) String from,
                     @RequestParam(required = false) String to,
                     @AuthenticationPrincipal AppUserPrincipal actor, Model model) {
        model.addAttribute("businessDate", calendar.today());
        model.addAttribute("businessZone", calendar.zone());
        if (actor.hasRole(Role.TECHNICIAN)) {
            model.addAttribute("mine", reports.technicianSummary(actor.getId()));
            model.addAttribute("queue", workOrders.search(WorkOrderFilter.activeFor(actor.getId()),
                    WorkOrderService.pageable(0, LIST_SIZE, "dueDate,asc"), actor));
            return "dashboard";
        }

        Long site = toLong(siteId);
        Summary summary;
        try {
            summary = reports.summary(site, toDate(from), toDate(to));
        } catch (BusinessRuleException e) {
            model.addAttribute("failure", "\"To\" must not be before \"from\"; showing the last 30 days.");
            summary = reports.summary(site, null, null);
        }
        LocalDate today = summary.businessDate();
        model.addAttribute("summary", summary);
        // The same period as the figures above. A period too long for a daily chart is not an error
        // on this page: the chart is left out and the page says why.
        try {
            model.addAttribute("trend", reports.dailyTrend(site, summary.from(), summary.to()));
        } catch (BusinessRuleException e) {
            model.addAttribute("trendMaxDays", ReportService.MAX_TREND_DAYS);
        }
        model.addAttribute("sites", sites.listAll());
        model.addAttribute("overdue", workOrders.search(
                new WorkOrderFilter(null, null, null, site, null, null, null, true, null, null, null),
                WorkOrderService.pageable(0, LIST_SIZE, "dueDate,asc"), actor));
        model.addAttribute("upcoming", plans.search(
                new PlanFilter(null, site, true, today.plusDays(summary.upcomingDays())),
                MaintenancePlanService.pageable(0, LIST_SIZE, null)));
        model.addAttribute("failures", inspections.search(
                new InspectionFilter(null, site, null, true, null, null),
                InspectionService.pageable(0, LIST_SIZE, null)));
        return "dashboard";
    }
}
