package com.portfolio.assetops.reporting;

import com.portfolio.assetops.common.BusinessCalendar;
import com.portfolio.assetops.reporting.ReportDtos.ReportFilter;
import com.portfolio.assetops.reporting.ReportDtos.Summary;
import com.portfolio.assetops.reporting.ReportDtos.Trend;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.time.LocalDate;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * {@code /api/v1/reports}: dashboard metrics, the daily trend, and the CSV and PDF exports. Admins and
 * supervisors only.
 */
@RestController
@RequestMapping("/api/v1/reports")
public class ReportApiController {

    private final ReportService reports;
    private final WorkOrderCsvExport csv;
    private final WorkOrderPdfExport pdf;
    private final BusinessCalendar calendar;

    public ReportApiController(ReportService reports, WorkOrderCsvExport csv, WorkOrderPdfExport pdf,
                               BusinessCalendar calendar) {
        this.reports = reports;
        this.csv = csv;
        this.pdf = pdf;
        this.calendar = calendar;
    }

    /** Optional {@code siteId}; {@code from}/{@code to} default to the last 30 days. */
    @GetMapping("/summary")
    Summary summary(@RequestParam(required = false) Long siteId,
                    @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                    @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return reports.summary(siteId, from, to);
    }

    /**
     * Orders created and completed per business date (zero-filled). Same parameters and defaults as
     * the summary; the period may cover at most {@value ReportService#MAX_TREND_DAYS} days.
     */
    @GetMapping("/trend")
    Trend trend(@RequestParam(required = false) Long siteId,
                @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return reports.dailyTrend(siteId, from, to);
    }

    /** Filters: status, siteId, from, to, dateField (DUE, CREATED, COMPLETED). */
    @GetMapping("/work-orders.csv")
    void workOrdersCsv(@ModelAttribute ReportFilter filter, HttpServletResponse response) throws IOException {
        csv.write(filter, response);
    }

    /**
     * The same report as a printable PDF (JasperReports). Same filters as the CSV; at most
     * {@value WorkOrderPdfExport#MAX_ROWS} rows, otherwise 400. No {@code produces} condition: it would
     * also apply to the problem+json error response.
     */
    @GetMapping("/work-orders.pdf")
    ResponseEntity<byte[]> workOrdersPdf(@ModelAttribute ReportFilter filter) {
        byte[] body = pdf.render(filter);
        return ResponseEntity.ok()
                .contentType(MediaType.APPLICATION_PDF)
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment()
                        .filename("work-orders-" + calendar.today() + ".pdf").build().toString())
                .cacheControl(CacheControl.noStore())
                .body(body);
    }
}
