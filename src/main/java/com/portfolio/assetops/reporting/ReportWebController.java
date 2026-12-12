package com.portfolio.assetops.reporting;

import static com.portfolio.assetops.common.LenientParams.toDate;
import static com.portfolio.assetops.common.LenientParams.toEnum;
import static com.portfolio.assetops.common.LenientParams.toLong;

import com.portfolio.assetops.asset.SiteService;
import com.portfolio.assetops.common.BusinessRuleException;
import com.portfolio.assetops.reporting.ReportDtos.DateField;
import com.portfolio.assetops.reporting.ReportDtos.ReportFilter;
import com.portfolio.assetops.workorder.WorkOrderStatus;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.util.UriComponentsBuilder;

/** Work order report page: filters, a preview of the first rows and a link to the full CSV. */
@Controller
public class ReportWebController {

    static final int PREVIEW_ROWS = 50;

    private final ReportService reports;
    private final SiteService sites;

    public ReportWebController(ReportService reports, SiteService sites) {
        this.reports = reports;
        this.sites = sites;
    }

    @GetMapping("/reports")
    String report(@RequestParam(required = false) String status,
                  @RequestParam(required = false) String siteId,
                  @RequestParam(required = false) String from,
                  @RequestParam(required = false) String to,
                  @RequestParam(required = false) String dateField,
                  Model model) {
        ReportFilter filter = new ReportFilter(toEnum(WorkOrderStatus.class, status), toLong(siteId), toDate(from),
                toDate(to), toEnum(DateField.class, dateField));
        try {
            model.addAttribute("total", reports.countRows(filter));
            model.addAttribute("rows", reports.preview(filter, PREVIEW_ROWS));
        } catch (BusinessRuleException e) {
            model.addAttribute("failure", "\"To\" must not be before \"from\".");
            filter = new ReportFilter(filter.status(), filter.siteId(), null, null, filter.dateField());
            model.addAttribute("total", reports.countRows(filter));
            model.addAttribute("rows", reports.preview(filter, PREVIEW_ROWS));
        }
        model.addAttribute("filter", filter);
        model.addAttribute("previewRows", PREVIEW_ROWS);
        model.addAttribute("maxExport", ReportService.MAX_EXPORT_ROWS);
        model.addAttribute("csvLink", exportLink("/api/v1/reports/work-orders.csv", filter));
        model.addAttribute("pdfLink", exportLink("/api/v1/reports/work-orders.pdf", filter));
        model.addAttribute("maxPdf", WorkOrderPdfExport.MAX_ROWS);
        model.addAttribute("statuses", WorkOrderStatus.values());
        model.addAttribute("dateFields", DateField.values());
        model.addAttribute("sites", sites.listAll());
        return "reports/work-orders";
    }

    static String exportLink(String path, ReportFilter f) {
        UriComponentsBuilder b = UriComponentsBuilder.fromPath(path);
        if (f.status() != null) {
            b.queryParam("status", f.status());
        }
        if (f.siteId() != null) {
            b.queryParam("siteId", f.siteId());
        }
        if (f.from() != null) {
            b.queryParam("from", f.from());
        }
        if (f.to() != null) {
            b.queryParam("to", f.to());
        }
        if (f.dateField() != null) {
            b.queryParam("dateField", f.dateField());
        }
        return b.build().encode().toUriString();
    }

}
