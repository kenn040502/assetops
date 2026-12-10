package com.portfolio.assetops.maintenance;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.flash;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.model;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrlPattern;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.portfolio.assetops.IntegrationTestSupport;
import com.portfolio.assetops.asset.Asset;
import com.portfolio.assetops.security.AppUserPrincipal;
import com.portfolio.assetops.user.Role;
import java.time.LocalDate;
import java.time.ZoneId;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/** Browser workflows for maintenance plans and inspections, through the HTML forms. */
class MaintenanceAndInspectionWebIT extends IntegrationTestSupport {

    @Autowired
    JdbcTemplate jdbc;

    AppUserPrincipal supervisor;
    AppUserPrincipal tech;
    Asset asset;
    LocalDate today;

    @BeforeEach
    void setUp() {
        supervisor = principal(newUser(Role.SUPERVISOR));
        tech = principal(newUser(Role.TECHNICIAN));
        asset = newAsset();
        today = LocalDate.now(ZoneId.of("Asia/Kuching"));
    }

    @Test
    void supervisorCreatesAPlanAndGeneratesItsWorkOrder() throws Exception {
        mvc.perform(get("/maintenance-plans/new").param("assetId", asset.getId().toString()).with(user(supervisor)))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString(asset.getAssetCode())));

        String location = mvc.perform(post("/maintenance-plans").with(user(supervisor)).with(csrf())
                        .param("assetId", asset.getId().toString()).param("title", "Monthly walk-round")
                        .param("intervalDays", "30").param("nextDueDate", today.toString()).param("priority", "LOW"))
                .andExpect(redirectedUrlPattern("/maintenance-plans/*"))
                .andReturn().getResponse().getRedirectedUrl();
        long id = Long.parseLong(location.substring(location.lastIndexOf('/') + 1));

        mvc.perform(post("/maintenance-plans/{id}/generate", id).with(user(supervisor)).with(csrf()))
                .andExpect(flash().attribute("success", "1 work order(s) generated."));
        mvc.perform(post("/maintenance-plans/{id}/generate", id).with(user(supervisor)).with(csrf()))
                .andExpect(flash().attribute("success", containsString("Nothing to generate")));

        mvc.perform(get("/maintenance-plans/{id}", id).with(user(supervisor)))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Monthly walk-round")))
                .andExpect(content().string(containsString("/work-orders/")));
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM work_orders WHERE plan_id = ?", Integer.class, id))
                .isEqualTo(1);
    }

    @Test
    void planFormShowsFieldErrorsAndEditCanDeactivate() throws Exception {
        mvc.perform(post("/maintenance-plans").with(user(supervisor)).with(csrf())
                        .param("assetId", asset.getId().toString()).param("title", "")
                        .param("intervalDays", "0").param("nextDueDate", today.minusDays(1).toString())
                        .param("priority", "LOW"))
                .andExpect(status().isOk())
                .andExpect(model().attributeHasFieldErrors("form", "title", "intervalDays"));

        String location = mvc.perform(post("/maintenance-plans").with(user(supervisor)).with(csrf())
                        .param("assetId", asset.getId().toString()).param("title", "Monthly check")
                        .param("intervalDays", "30").param("nextDueDate", today.plusDays(3).toString())
                        .param("priority", "MEDIUM"))
                .andReturn().getResponse().getRedirectedUrl();
        long id = Long.parseLong(location.substring(location.lastIndexOf('/') + 1));

        mvc.perform(get("/maintenance-plans/{id}/edit", id).with(user(supervisor)))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("name=\"version\"")));
        // An unchecked checkbox sends only Spring's "_active" marker: the plan becomes inactive.
        mvc.perform(post("/maintenance-plans/{id}", id).with(user(supervisor)).with(csrf())
                        .param("assetId", asset.getId().toString()).param("title", "Monthly check")
                        .param("intervalDays", "30").param("nextDueDate", today.plusDays(3).toString())
                        .param("priority", "MEDIUM").param("_active", "on").param("version", "0"))
                .andExpect(flash().attribute("success", "Maintenance plan updated."));
        assertThat(jdbc.queryForObject("SELECT active FROM maintenance_plans WHERE id = ?", Boolean.class, id))
                .isFalse();
    }

    @Test
    void techniciansSeePlansButCannotManageThem() throws Exception {
        long id = jdbcPlan();

        mvc.perform(get("/maintenance-plans").with(user(tech))).andExpect(status().isOk());
        mvc.perform(get("/maintenance-plans/{id}", id).with(user(tech)))
                .andExpect(status().isOk())
                .andExpect(content().string(not(containsString("/generate"))));
        mvc.perform(get("/maintenance-plans/new").with(user(tech))).andExpect(status().isForbidden());
        mvc.perform(get("/maintenance-plans/{id}/edit", id).with(user(tech))).andExpect(status().isForbidden());
        mvc.perform(post("/maintenance-plans/{id}/generate", id).with(user(tech)).with(csrf()))
                .andExpect(status().isForbidden());
    }

    @Test
    void inspectionFailureToCorrectiveOrderInTheBrowser() throws Exception {
        mvc.perform(get("/inspections/new").param("assetId", asset.getId().toString()).with(user(tech)))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("type=\"datetime-local\"")));

        // A failure without observations is refused with a field error.
        mvc.perform(post("/inspections").with(user(tech)).with(csrf())
                        .param("assetId", asset.getId().toString()).param("outcome", "FAIL").param("notes", ""))
                .andExpect(status().isOk())
                .andExpect(model().attributeHasFieldErrors("form", "notes"));

        String location = mvc.perform(post("/inspections").with(user(tech)).with(csrf())
                        .param("assetId", asset.getId().toString()).param("outcome", "FAIL")
                        .param("notes", "Oil leak at gearbox").param("inspectedAt", today.minusDays(1) + "T08:15"))
                .andExpect(redirectedUrlPattern("/inspections/*"))
                .andReturn().getResponse().getRedirectedUrl();
        long id = Long.parseLong(location.substring(location.lastIndexOf('/') + 1));

        // The technician sees the failure but not the corrective form.
        mvc.perform(get("/inspections/{id}", id).with(user(tech)))
                .andExpect(content().string(containsString("Awaiting a supervisor")))
                .andExpect(content().string(not(containsString("/corrective-order"))));
        mvc.perform(get("/inspections/{id}", id).with(user(supervisor)))
                .andExpect(content().string(containsString("/inspections/" + id + "/corrective-order")));

        mvc.perform(post("/inspections/{id}/corrective-order", id).with(user(supervisor)).with(csrf())
                        .param("priority", "HIGH").param("dueDate", today.plusDays(2).toString()).param("version", "0"))
                .andExpect(redirectedUrlPattern("/work-orders/*"))
                .andExpect(flash().attribute("success", containsString("Corrective work order")));
        // A second submission of the same form (e.g. double click, back button) is refused.
        mvc.perform(post("/inspections/{id}/corrective-order", id).with(user(supervisor)).with(csrf())
                        .param("priority", "HIGH").param("dueDate", today.plusDays(2).toString()).param("version", "0"))
                .andExpect(status().isConflict());
        mvc.perform(post("/inspections/{id}/corrective-order", id).with(user(tech)).with(csrf())
                        .param("priority", "HIGH").param("dueDate", today.plusDays(2).toString()).param("version", "1"))
                .andExpect(status().isForbidden());

        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM work_orders WHERE asset_id = ?", Integer.class,
                asset.getId())).isEqualTo(1);
    }

    @Test
    void listPagesToleratesBadFilters() throws Exception {
        mvc.perform(get("/inspections").param("outcome", "BOGUS").param("from", "not-a-date").with(user(tech)))
                .andExpect(status().isOk());
        mvc.perform(get("/maintenance-plans").param("siteId", "x").param("status", "weird").with(user(tech)))
                .andExpect(status().isOk());
        mvc.perform(get("/assets/{id}", asset.getId()).with(user(tech)))
                .andExpect(content().string(containsString("/inspections/new?assetId=" + asset.getId())));
    }

    private long jdbcPlan() {
        jdbc.update("""
                INSERT INTO maintenance_plans (asset_id, title, interval_days, next_due_date, priority, active,
                    created_by, created_at, updated_at, version)
                VALUES (?, 'Seeded plan', 30, ?, 'LOW', TRUE, ?, NOW(6), NOW(6), 0)""",
                asset.getId(), today, supervisor.getId());
        return jdbc.queryForObject("SELECT MAX(id) FROM maintenance_plans WHERE asset_id = ?", Long.class,
                asset.getId());
    }
}
