package com.portfolio.assetops.reporting;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.model;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.portfolio.assetops.IntegrationTestSupport;
import com.portfolio.assetops.asset.Site;
import com.portfolio.assetops.reporting.ReportDtos.TechnicianSummary;
import com.portfolio.assetops.security.AppUserPrincipal;
import com.portfolio.assetops.user.Role;
import com.portfolio.assetops.user.User;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Phase 5 gate: dashboard metrics agree with a known set of database fixtures, and the CSV export
 * works and neutralises formulas. Fixtures are inserted with SQL on a fresh site so every timestamp,
 * status and date is exact, and the site filter isolates them from other tests' data.
 */
class ReportingIT extends IntegrationTestSupport {

    private static final ZoneId BUSINESS_ZONE = ZoneId.of("Asia/Kuching");

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    ObjectMapper json;

    AppUserPrincipal supervisor;
    AppUserPrincipal tech;
    User techUser;
    Site site;
    LocalDate today;
    LocalDateTime nowUtc;
    long active1;
    long completedOrder;
    long assignedOverdue;
    long verifiedOrder;

    @BeforeEach
    void fixtures() {
        supervisor = principal(newUser(Role.SUPERVISOR));
        techUser = newUser(Role.TECHNICIAN);
        tech = principal(techUser);
        site = newSite();
        today = LocalDate.now(BUSINESS_ZONE);
        nowUtc = LocalDateTime.now(ZoneOffset.UTC).truncatedTo(ChronoUnit.SECONDS);

        // Assets: 2 active, 1 out of service, 1 retired.
        active1 = asset("ACTIVE");
        long active2 = asset("ACTIVE");
        asset("OUT_OF_SERVICE");
        long retired = asset("RETIRED");

        // Work orders. Outstanding: OPEN x2, ASSIGNED, IN_PROGRESS = 4; overdue: 2.
        order(active1, "OPEN", null, today.plusDays(3), nowUtc, "Open, not due yet");
        order(active1, "OPEN", null, today.minusDays(1), nowUtc, "Open and overdue");
        assignedOverdue = order(active2, "ASSIGNED", techUser.getId(), today.minusDays(5), nowUtc,
                "Assigned and overdue");
        order(active2, "IN_PROGRESS", techUser.getId(), today.plusDays(1), nowUtc, "In progress");
        completedOrder = order(active1, "COMPLETED", techUser.getId(), today.minusDays(3), nowUtc,
                "=HYPERLINK(\"http://evil.example\",\"click\")");
        jdbc.update("UPDATE work_orders SET completion_notes = '+cmd|calc', completed_at = ? WHERE id = ?",
                nowUtc.minusDays(2), completedOrder);
        long verified = verifiedOrder = order(active2, "VERIFIED", techUser.getId(), today.minusDays(40), nowUtc.minusDays(45),
                "Verified long ago, comma, and \"quotes\"");
        jdbc.update("""
                UPDATE work_orders SET completion_notes = 'done', completed_at = ?, verified_by = ?, verified_at = ?
                WHERE id = ?""", nowUtc.minusDays(40), supervisor.getId(), nowUtc.minusDays(39), verified);
        order(retired, "CANCELLED", null, today.minusDays(10), nowUtc, "Cancelled");

        // Plans: due in 10 and in exactly 30 days count; 31 days and inactive do not.
        plan(active1, today.plusDays(10), true);
        plan(active2, today.plusDays(30), true);
        plan(active1, today.plusDays(31), true);
        plan(active2, today.plusDays(5), false);

        // Inspections: failures 1 and 2 days ago are in the period, 60 days ago is not; one has a corrective order.
        inspection(active1, "FAIL", nowUtc.minusDays(1), null);
        inspection(active2, "FAIL", nowUtc.minusDays(60), null);
        inspection(active1, "FAIL", nowUtc.minusDays(2), completedOrder);
        inspection(active2, "PASS", nowUtc, null);
    }

    @Test
    void summaryAgreesWithTheFixtures() throws Exception {
        mvc.perform(get("/api/v1/reports/summary").param("siteId", site.getId().toString()).with(user(supervisor)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.from").value(today.minusDays(29).toString()))
                .andExpect(jsonPath("$.to").value(today.toString()))
                .andExpect(jsonPath("$.activeAssets").value(2))
                .andExpect(jsonPath("$.outOfServiceAssets").value(1))
                .andExpect(jsonPath("$.openOrders").value(2))
                .andExpect(jsonPath("$.assignedOrders").value(1))
                .andExpect(jsonPath("$.inProgressOrders").value(1))
                .andExpect(jsonPath("$.outstandingOrders").value(4))
                .andExpect(jsonPath("$.overdueOrders").value(2))
                .andExpect(jsonPath("$.awaitingVerification").value(1))
                .andExpect(jsonPath("$.ordersCreatedInPeriod").value(6))
                .andExpect(jsonPath("$.ordersCompletedInPeriod").value(1))
                .andExpect(jsonPath("$.upcomingMaintenance").value(2))
                .andExpect(jsonPath("$.failedInspectionsInPeriod").value(2))
                .andExpect(jsonPath("$.failuresAwaitingCorrection").value(2));
    }

    @Test
    void aWiderPeriodCountsTheOlderEvents() throws Exception {
        mvc.perform(get("/api/v1/reports/summary").param("siteId", site.getId().toString())
                        .param("from", today.minusDays(70).toString()).param("to", today.toString())
                        .with(user(supervisor)))
                .andExpect(jsonPath("$.ordersCreatedInPeriod").value(7))
                .andExpect(jsonPath("$.ordersCompletedInPeriod").value(2))
                .andExpect(jsonPath("$.failedInspectionsInPeriod").value(3))
                // Snapshot figures do not depend on the period.
                .andExpect(jsonPath("$.overdueOrders").value(2));
    }

    @Test
    void dashboardFiguresMatchTheListsTheyLinkTo() throws Exception {
        String siteId = site.getId().toString();
        JsonNode summary = json.readTree(mvc.perform(get("/api/v1/reports/summary").param("siteId", siteId)
                .with(user(supervisor))).andReturn().getResponse().getContentAsString());

        assertThat(total("/api/v1/work-orders?active=true&siteId=" + siteId))
                .isEqualTo(summary.get("outstandingOrders").asLong());
        assertThat(total("/api/v1/work-orders?overdue=true&siteId=" + siteId))
                .isEqualTo(summary.get("overdueOrders").asLong());
        assertThat(total("/api/v1/work-orders?status=COMPLETED&siteId=" + siteId))
                .isEqualTo(summary.get("awaitingVerification").asLong());
        assertThat(total("/api/v1/inspections?awaitingCorrection=true&siteId=" + siteId))
                .isEqualTo(summary.get("failuresAwaitingCorrection").asLong());
        assertThat(total("/api/v1/maintenance-plans?active=true&dueBefore=" + today.plusDays(30) + "&siteId=" + siteId))
                .isEqualTo(summary.get("upcomingMaintenance").asLong());
    }

    @Test
    void dashboardPagesForEachRole() throws Exception {
        mvc.perform(get("/").param("siteId", site.getId().toString()).with(user(supervisor)))
                .andExpect(status().isOk())
                .andExpect(model().attributeExists("summary", "overdue", "upcoming", "failures"))
                .andExpect(content().string(containsString("Overdue orders")));
        // Technicians get only their own figures: 1 assigned (overdue), 1 in progress, 1 awaiting verification.
        mvc.perform(get("/").with(user(tech)))
                .andExpect(status().isOk())
                .andExpect(model().attribute("mine", new TechnicianSummary(1, 1, 1, 1)))
                .andExpect(model().attributeDoesNotExist("summary"));
        // Bad filter values on the page fall back instead of failing.
        mvc.perform(get("/").param("from", today.toString()).param("to", today.minusDays(5).toString())
                        .param("siteId", "abc").with(user(supervisor)))
                .andExpect(status().isOk())
                .andExpect(model().attributeExists("failure"));
    }

    @Test
    void reportsAreForManagersOnly() throws Exception {
        mvc.perform(get("/api/v1/reports/summary").with(user(tech))).andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/reports/work-orders.csv").with(user(tech))).andExpect(status().isForbidden());
        mvc.perform(get("/reports").with(user(tech))).andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/reports/summary")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/reports/summary").param("from", "2026-12-10").param("to", "2026-12-01")
                        .with(user(supervisor)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors.to").value("must not be before from"));
    }

    @Test
    void csvExportContainsTheFilteredRowsWithFormulasNeutralised() throws Exception {
        byte[] body = mvc.perform(get("/api/v1/reports/work-orders.csv").param("siteId", site.getId().toString())
                        .with(user(supervisor)))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Type", containsString("text/csv")))
                .andExpect(header().string("Content-Disposition",
                        containsString("attachment; filename=\"work-orders-" + today + ".csv\"")))
                .andReturn().getResponse().getContentAsByteArray();
        String csv = new String(body, StandardCharsets.UTF_8);

        assertThat(csv).startsWith("﻿\"Work order\",\"Asset code\"");
        List<String> lines = csv.lines().toList();
        assertThat(lines).hasSize(1 + 7); // header + every order at the site
        String completedLine = lines.stream().filter(l -> l.startsWith("\"" + completedOrder + "\"")).findFirst()
                .orElseThrow();
        assertThat(completedLine)
                .contains("\"'=HYPERLINK(\"\"http://evil.example\"\",\"\"click\"\")\"")
                .contains("\"'+cmd|calc\"")
                .doesNotContain(",\"=HYPERLINK");
        assertThat(csv).contains("\"Verified long ago, comma, and \"\"quotes\"\"\"");
        // Sorted by due date: the verified order (due 40 days ago) comes first and is not overdue, because it is closed.
        assertThat(lines.get(1)).startsWith("\"" + verifiedOrder + "\"").contains(",\"No\",");
        assertThat(lines.stream().filter(l -> l.startsWith("\"" + assignedOverdue + "\"")).findFirst().orElseThrow())
                .contains(",\"Yes\",");
    }

    @Test
    void csvFiltersByStatusAndDate() throws Exception {
        String siteId = site.getId().toString();
        assertThat(csvRows("siteId=" + siteId + "&status=OPEN")).isEqualTo(2);
        assertThat(csvRows("siteId=" + siteId + "&dateField=COMPLETED&from=" + today.minusDays(7) + "&to=" + today))
                .isEqualTo(1);
        assertThat(csvRows("siteId=" + siteId + "&dateField=DUE&from=" + today + "&to=" + today.plusDays(7)))
                .isEqualTo(2);
        mvc.perform(get("/api/v1/reports/work-orders.csv").param("status", "BOGUS").with(user(supervisor)))
                .andExpect(status().isBadRequest());

        mvc.perform(get("/reports").param("siteId", siteId).param("status", "OPEN").with(user(supervisor)))
                .andExpect(status().isOk())
                .andExpect(model().attribute("total", 2L))
                .andExpect(content().string(containsString("/api/v1/reports/work-orders.csv?status=OPEN&amp;siteId=" + siteId)));
    }

    // ---- helpers ------------------------------------------------------------------------------

    private long total(String url) throws Exception {
        String body = mvc.perform(get(url).with(user(supervisor))).andReturn().getResponse().getContentAsString();
        return json.readTree(body).get("totalElements").asLong();
    }

    private int csvRows(String query) throws Exception {
        String csv = mvc.perform(get("/api/v1/reports/work-orders.csv?" + query).with(user(supervisor)))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        return (int) csv.lines().count() - 1;
    }

    private long asset(String status) {
        jdbc.update("""
                INSERT INTO assets (site_id, asset_code, name, category, criticality, status, created_at, updated_at, version)
                VALUES (?, ?, 'Report fixture', 'PUMP', 'MEDIUM', ?, ?, ?, 0)""",
                site.getId(), uniqueAssetCode(), status, nowUtc, nowUtc);
        return lastId();
    }

    private long order(long assetId, String status, Long assigneeId, LocalDate due, LocalDateTime createdAt,
                       String description) {
        boolean done = status.equals("COMPLETED") || status.equals("VERIFIED");
        jdbc.update("""
                INSERT INTO work_orders (asset_id, assignee_id, created_by, type, priority, status, description, due_date,
                    completion_notes, completed_at, verified_by, verified_at, status_reason, created_at, updated_at, version)
                VALUES (?, ?, ?, 'CORRECTIVE', 'MEDIUM', ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 0)""",
                assetId, assigneeId, supervisor.getId(), status, description, due,
                done ? "notes" : null, done ? createdAt : null,
                status.equals("VERIFIED") ? supervisor.getId() : null, status.equals("VERIFIED") ? createdAt : null,
                status.equals("CANCELLED") ? "fixture" : null, createdAt, createdAt);
        return lastId();
    }

    private void plan(long assetId, LocalDate next, boolean active) {
        jdbc.update("""
                INSERT INTO maintenance_plans (asset_id, title, interval_days, next_due_date, priority, active, created_by,
                    created_at, updated_at, version)
                VALUES (?, 'Fixture plan', 30, ?, 'LOW', ?, ?, ?, ?, 0)""",
                assetId, next, active, supervisor.getId(), nowUtc, nowUtc);
    }

    private void inspection(long assetId, String outcome, LocalDateTime at, Long correctiveOrderId) {
        jdbc.update("""
                INSERT INTO inspections (asset_id, inspector_id, inspected_at, outcome, notes, corrective_order_id,
                    created_at, updated_at, version)
                VALUES (?, ?, ?, ?, 'fixture', ?, ?, ?, 0)""",
                assetId, techUser.getId(), at, outcome, correctiveOrderId, nowUtc, nowUtc);
    }

    private long lastId() {
        return jdbc.queryForObject("SELECT LAST_INSERT_ID()", Long.class);
    }
}
