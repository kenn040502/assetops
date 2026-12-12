package com.portfolio.assetops.reporting;

import com.portfolio.assetops.asset.AssetDtos.SiteView;
import com.portfolio.assetops.asset.SiteService;
import com.portfolio.assetops.common.BusinessCalendar;
import com.portfolio.assetops.common.BusinessRuleException;
import com.portfolio.assetops.reporting.ReportDtos.ReportFilter;
import com.portfolio.assetops.reporting.ReportDtos.ReportRow;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import net.sf.jasperreports.engine.JRException;
import net.sf.jasperreports.engine.JasperExportManager;
import net.sf.jasperreports.engine.JasperFillManager;
import net.sf.jasperreports.engine.JasperPrint;
import net.sf.jasperreports.engine.JasperReport;
import net.sf.jasperreports.engine.data.JRMapCollectionDataSource;
import net.sf.jasperreports.engine.util.JRLoader;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

/**
 * Renders the work order report as a PDF with JasperReports (ADR-41).
 *
 * <ul>
 *   <li>The template is compiled at build time; it is loaded once here, and a missing or broken
 *       template stops the application from starting rather than failing on first use.</li>
 *   <li>Rows come from the same {@link ReportService} query, filters and authorization as the
 *       preview and the CSV, so the three can never disagree.</li>
 *   <li>The service formats every value (labels, dates in the business zone); the template only
 *       lays them out. Text is rendered as plain text, never as markup.</li>
 *   <li>A PDF is built in memory, so it is limited to {@value #MAX_ROWS} rows. Larger extracts
 *       belong in the CSV, which streams.</li>
 * </ul>
 */
@Component
public class WorkOrderPdfExport {

    public static final int MAX_ROWS = 2_000;
    static final String TEMPLATE = "reports/work-orders.jasper";

    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH);
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("d MMM yyyy HH:mm", Locale.ENGLISH);

    private final ReportService reports;
    private final SiteService sites;
    private final BusinessCalendar calendar;
    private final JasperReport template;
    private final int maxRows;

    @Autowired
    public WorkOrderPdfExport(ReportService reports, SiteService sites, BusinessCalendar calendar) {
        this(reports, sites, calendar, MAX_ROWS);
    }

    WorkOrderPdfExport(ReportService reports, SiteService sites, BusinessCalendar calendar, int maxRows) {
        this.reports = reports;
        this.sites = sites;
        this.calendar = calendar;
        this.maxRows = maxRows;
        this.template = loadTemplate();
    }

    /** Checks access and the row limit first, then fills and exports the report. */
    public byte[] render(ReportFilter filter) {
        long total = reports.countRows(filter);
        if (total > maxRows) {
            throw new BusinessRuleException("filter", "the PDF holds at most " + maxRows
                    + " work orders and these filters match " + total + "; narrow the filters or use the CSV");
        }
        List<Map<String, ?>> rows = new ArrayList<>();
        reports.export(filter, row -> {
            if (rows.size() < maxRows) { // orders created after the count do not push the PDF past the limit
                rows.add(fields(row));
            }
        });

        Map<String, Object> parameters = new HashMap<>();
        parameters.put("FilterSummary", describe(filter));
        parameters.put("GeneratedAt", "Generated " + TIME.format(calendar.toBusinessTime(calendar.now()))
                + " (" + calendar.zone() + ")");
        parameters.put("REPORT_LOCALE", Locale.ENGLISH);
        try {
            JasperPrint print = JasperFillManager.fillReport(template, parameters, new JRMapCollectionDataSource(rows));
            return JasperExportManager.exportReportToPdf(print);
        } catch (JRException e) {
            throw new IllegalStateException("Could not render the work order PDF", e);
        }
    }

    static Map<String, ?> fields(ReportRow r) {
        Map<String, Object> f = new HashMap<>();
        f.put("id", String.valueOf(r.id()));
        f.put("asset", r.assetCode() + "\n" + r.assetName());
        f.put("site", r.siteCode());
        f.put("type", r.type().label());
        f.put("priority", r.priority().label());
        f.put("status", r.status().label());
        f.put("overdue", r.overdue() ? "Overdue" : null);
        f.put("due", DATE.format(r.dueDate()));
        f.put("assignee", r.assigneeName());
        f.put("description", r.description());
        return f;
    }

    /** One line describing the filters, so a printed copy says what it contains. */
    String describe(ReportFilter f) {
        List<String> parts = new ArrayList<>();
        parts.add(f.status() == null ? "All statuses" : "Status: " + f.status().label());
        if (f.siteId() == null) {
            parts.add("all sites");
        } else {
            parts.add("site " + sites.listAll().stream().filter(s -> s.id().equals(f.siteId())).findFirst()
                    .map(SiteView::code).orElse("#" + f.siteId()));
        }
        String field = f.effectiveDateField().label().toLowerCase(Locale.ENGLISH);
        if (f.from() != null && f.to() != null) {
            parts.add(field + " " + date(f.from()) + " to " + date(f.to()));
        } else if (f.from() != null) {
            parts.add(field + " from " + date(f.from()));
        } else if (f.to() != null) {
            parts.add(field + " up to " + date(f.to()));
        }
        return String.join(" · ", parts);
    }

    private static String date(LocalDate date) {
        return DATE.format(date);
    }

    private static JasperReport loadTemplate() {
        ClassPathResource resource = new ClassPathResource(TEMPLATE);
        if (!resource.exists()) {
            throw new IllegalStateException(TEMPLATE + " is missing from the classpath. It is compiled from "
                    + "src/main/jasperreports by the Maven build: run ./mvnw process-classes");
        }
        try (InputStream in = resource.getInputStream()) {
            return (JasperReport) JRLoader.loadObject(in);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        } catch (JRException e) {
            throw new IllegalStateException("Could not load " + TEMPLATE, e);
        }
    }
}
