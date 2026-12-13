package com.portfolio.assetops.reporting;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.lowagie.text.pdf.PdfReader;
import com.lowagie.text.pdf.parser.PdfTextExtractor;
import com.portfolio.assetops.asset.AssetDtos.SiteView;
import com.portfolio.assetops.asset.SiteService;
import com.portfolio.assetops.common.BusinessCalendar;
import com.portfolio.assetops.common.BusinessRuleException;
import com.portfolio.assetops.reporting.ReportDtos.DateField;
import com.portfolio.assetops.reporting.ReportDtos.ReportFilter;
import com.portfolio.assetops.reporting.ReportDtos.ReportRow;
import com.portfolio.assetops.workorder.Priority;
import com.portfolio.assetops.workorder.WorkOrderStatus;
import com.portfolio.assetops.workorder.WorkOrderType;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.function.Consumer;
import java.util.stream.IntStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Renders real PDFs from the build-compiled template (no Spring, no database) and reads them back
 * with OpenPDF's text extractor, so the assertions are about what a reader actually sees.
 */
class WorkOrderPdfExportTest {

    private static final ZoneId KUCHING = ZoneId.of("Asia/Kuching");
    private static final ReportFilter ALL = new ReportFilter(null, null, null, null, null);

    ReportService reports;
    SiteService sites;
    BusinessCalendar calendar;
    WorkOrderPdfExport export;

    @BeforeEach
    void setUp() {
        reports = mock(ReportService.class);
        sites = mock(SiteService.class);
        calendar = mock(BusinessCalendar.class);
        Instant now = Instant.parse("2026-12-12T06:30:00Z"); // 14:30 in Kuching
        when(calendar.now()).thenReturn(now);
        when(calendar.zone()).thenReturn(KUCHING);
        when(calendar.toBusinessTime(now)).thenReturn(now.atZone(KUCHING));
        when(sites.listAll()).thenReturn(List.of(new SiteView(7L, "NBK", "Fictional North Base")));
        export = new WorkOrderPdfExport(reports, sites, calendar, 150);
    }

    @Test
    void rendersTheRowsFiltersAndTotalsAsText() throws Exception {
        ReportFilter filter = new ReportFilter(WorkOrderStatus.IN_PROGRESS, 7L, LocalDate.of(2026, 12, 1),
                LocalDate.of(2026, 12, 31), DateField.DUE);
        rows(filter, List.of(
                row(101, "NBK-P-101", true, "Abnormal vibration on drive-end bearing"),
                row(102, "NBK-C-201", false, "Replace intake filter")));

        byte[] pdf = export.render(filter);

        assertThat(new String(pdf, 0, 5, StandardCharsets.US_ASCII)).isEqualTo("%PDF-");
        String text = text(pdf, 1);
        assertThat(text)
                .contains("Work order report")
                .contains("Status: " + WorkOrderStatus.IN_PROGRESS.label() + " · site NBK · due date 1 Dec 2026 to 31 Dec 2026")
                .contains("Generated 12 Dec 2026 14:30 (Asia/Kuching)")
                .contains("NBK-P-101").contains("Centrifugal pump").contains("Abnormal vibration")
                .contains("NBK-C-201").contains("Overdue")
                .contains(WorkOrderType.CORRECTIVE.label()).contains(Priority.HIGH.label())
                .contains("15 Dec 2026").contains("Tech One")
                .contains("2 work orders")
                .contains("Page 1 of 1");
    }

    @Test
    void embedsTheDejaVuFontsSoOutputDoesNotDependOnTheServer() {
        rows(ALL, List.of(row(1, "NBK-P-101", false, "Check seal")));

        String raw = new String(export.render(ALL), StandardCharsets.ISO_8859_1);

        assertThat(raw).contains("DejaVuSans").contains("/FontFile2");
    }

    @Test
    void longReportsRepeatTheColumnHeaderAndNumberEveryPage() throws Exception {
        rows(ALL, IntStream.rangeClosed(1, 120).mapToObj(i -> row(i, "NBK-P-" + i, i % 3 == 0, "Routine check " + i))
                .toList());

        byte[] pdf = export.render(ALL);

        PdfReader reader = new PdfReader(pdf);
        int pages = reader.getNumberOfPages();
        assertThat(pages).isGreaterThan(1);
        for (int page = 1; page <= pages; page++) {
            assertThat(text(pdf, page)).contains("Description").contains("Page " + page + " of " + pages);
        }
        assertThat(text(pdf, pages)).contains("120 work orders");
        assertThat(text(pdf, 1)).contains("All statuses · all sites");
    }

    @Test
    void anEmptyResultStillProducesAReport() throws Exception {
        rows(ALL, List.of());

        String text = text(export.render(ALL), 1);

        assertThat(text).contains("Work order report").contains("0 work orders").contains("Page 1 of 1");
    }

    @Test
    void userTextIsPrintedLiterallyNotInterpretedAsMarkup() throws Exception {
        rows(ALL, List.of(row(5, "NBK-P-105", false, "<b>bold</b> & \"quoted\" ${not.an.expression}")));

        // The narrow description column wraps lines, so compare with whitespace collapsed.
        assertThat(text(export.render(ALL), 1).replaceAll("\\s+", " "))
                .contains("<b>bold</b> & \"quoted\" ${not.an.expression}");
    }

    @Test
    void refusesMoreRowsThanTheLimitBeforeReadingAnyRows() {
        when(reports.countRows(ALL)).thenReturn(151L);

        assertThatThrownBy(() -> export.render(ALL))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("at most 150 work orders and these filters match 151");
        verify(reports, never()).export(any(), any());
    }

    @Test
    void describesEachDateFieldAndOpenEndedRanges() {
        LocalDate d = LocalDate.of(2026, 11, 3);
        assertThat(export.describe(new ReportFilter(null, null, d, null, DateField.CREATED)))
                .isEqualTo("All statuses · all sites · created from 3 Nov 2026");
        assertThat(export.describe(new ReportFilter(null, 99L, null, d, DateField.COMPLETED)))
                .isEqualTo("All statuses · site #99 · completed up to 3 Nov 2026");
        assertThat(export.describe(ALL)).isEqualTo("All statuses · all sites");
    }

    // ---- helpers ------------------------------------------------------------------------------

    @SuppressWarnings("unchecked")
    private void rows(ReportFilter filter, List<ReportRow> rows) {
        when(reports.countRows(filter)).thenReturn((long) rows.size());
        doAnswer(call -> {
            rows.forEach(((Consumer<ReportRow>) call.getArgument(1))::accept);
            return null;
        }).when(reports).export(eq(filter), any());
    }

    private static ReportRow row(long id, String code, boolean overdue, String description) {
        return new ReportRow(id, code, "Centrifugal pump", "NBK", WorkOrderType.CORRECTIVE, Priority.HIGH,
                overdue ? WorkOrderStatus.IN_PROGRESS : WorkOrderStatus.OPEN, overdue, LocalDate.of(2026, 12, 15),
                "Tech One", description, Instant.parse("2026-12-01T00:00:00Z"), null, null, null, null);
    }

    private static String text(byte[] pdf, int page) throws Exception {
        PdfReader reader = new PdfReader(pdf);
        try {
            return new PdfTextExtractor(reader).getTextFromPage(page);
        } finally {
            reader.close();
        }
    }
}
