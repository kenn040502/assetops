package com.portfolio.assetops.reporting;

import com.portfolio.assetops.common.BusinessCalendar;
import com.portfolio.assetops.reporting.ReportDtos.ReportFilter;
import com.portfolio.assetops.reporting.ReportDtos.ReportRow;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.util.Arrays;
import java.util.List;
import org.springframework.stereotype.Component;

/** Writes the work order report as a CSV download (UTF-8 with BOM so Excel detects the encoding). */
@Component
public class WorkOrderCsvExport {

    static final List<String> HEADER = List.of("Work order", "Asset code", "Asset name", "Site", "Type", "Priority",
            "Status", "Overdue", "Due date", "Assignee", "Description", "Created", "Completed", "Completion notes",
            "Verified", "Verified by");

    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");

    private final ReportService reports;
    private final BusinessCalendar calendar;

    public WorkOrderCsvExport(ReportService reports, BusinessCalendar calendar) {
        this.reports = reports;
        this.calendar = calendar;
    }

    public void write(ReportFilter filter, HttpServletResponse response) throws IOException {
        // Runs the authorization check (and filter validation) before anything is committed to the response.
        reports.countRows(filter);
        response.setContentType("text/csv;charset=UTF-8");
        response.setHeader("Content-Disposition",
                "attachment; filename=\"work-orders-" + calendar.today() + ".csv\"");
        response.setHeader("Cache-Control", "no-store");
        Writer writer = new OutputStreamWriter(response.getOutputStream(), StandardCharsets.UTF_8);
        writer.write('﻿');
        CsvWriter csv = new CsvWriter(writer);
        csv.row(HEADER);
        reports.export(filter, row -> csv.row(cells(row)));
        writer.flush();
    }

    List<Object> cells(ReportRow r) {
        return Arrays.asList(r.id(), r.assetCode(), r.assetName(), r.siteCode(), r.type().label(),
                r.priority().label(), r.status().label(), r.overdue() ? "Yes" : "No", r.dueDate(),
                r.assigneeName(), r.description(), time(r.createdAt()), time(r.completedAt()), r.completionNotes(),
                time(r.verifiedAt()), r.verifiedByName());
    }

    private String time(Instant instant) {
        return instant == null ? null : TIME.format(calendar.toBusinessTime(instant));
    }
}
