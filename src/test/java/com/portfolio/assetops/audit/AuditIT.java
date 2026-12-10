package com.portfolio.assetops.audit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestBuilders.formLogin;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.portfolio.assetops.IntegrationTestSupport;
import com.portfolio.assetops.asset.Asset;
import com.portfolio.assetops.maintenance.MaintenancePlanService;
import com.portfolio.assetops.security.AppUserPrincipal;
import com.portfolio.assetops.user.Role;
import com.portfolio.assetops.user.User;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.ResultActions;

/**
 * Phase 5 gate: successful mutations produce audit events naming actor, action and entity; failed
 * ones produce none; no credential ever reaches the audit table; the log is read-only and admin-only.
 */
class AuditIT extends IntegrationTestSupport {

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    ObjectMapper json;

    @Autowired
    MaintenancePlanService plans;

    AppUserPrincipal admin;
    AppUserPrincipal supervisor;
    AppUserPrincipal tech;
    LocalDate today;

    @BeforeEach
    void users() {
        admin = principal(newUser(Role.ADMIN));
        supervisor = principal(newUser(Role.SUPERVISOR));
        tech = principal(newUser(Role.TECHNICIAN));
        today = LocalDate.now(ZoneId.of("Asia/Kuching"));
    }

    @Test
    void userAdministrationIsAuditedWithoutAnyPassword() throws Exception {
        String email = uniqueEmail(Role.TECHNICIAN);
        String initialPassword = "initial-Secret-pass-123";
        mvc.perform(post("/admin/users").with(user(admin)).with(csrf())
                        .param("email", email).param("displayName", "Audited Tech")
                        .param("role", "TECHNICIAN").param("password", initialPassword))
                .andExpect(status().is3xxRedirection());
        long userId = jdbc.queryForObject("SELECT id FROM users WHERE email = ?", Long.class, email);

        Map<String, Object> created = only("USER_CREATED", "USER", userId);
        assertThat(created.get("actor_id")).isEqualTo(admin.getId());
        assertThat((String) created.get("details")).contains(email).contains("TECHNICIAN");

        String newPassword = "reset-Secret-pass-456";
        long version = jdbc.queryForObject("SELECT version FROM users WHERE id = ?", Long.class, userId);
        mvc.perform(post("/admin/users/{id}", userId).with(user(admin)).with(csrf())
                        .param("displayName", "Audited Tech").param("role", "TECHNICIAN").param("enabled", "true")
                        .param("newPassword", newPassword).param("version", String.valueOf(version)))
                .andExpect(status().is3xxRedirection());

        Map<String, Object> reset = only("USER_PASSWORD_RESET", "USER", userId);
        assertThat(reset.get("actor_id")).isEqualTo(admin.getId());
        assertThat(reset.get("details")).isNull();
        String hash = jdbc.queryForObject("SELECT password_hash FROM users WHERE id = ?", String.class, userId);
        for (String secret : List.of(initialPassword, newPassword, hash)) {
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM audit_events WHERE details LIKE ?", Long.class,
                    "%" + secret + "%")).as("audit rows containing a credential").isZero();
        }
    }

    @Test
    void assetCreationIsAuditedAndARejectedDuplicateIsNot() throws Exception {
        long siteId = newSite().getId();
        String code = uniqueAssetCode();
        String body = json.writeValueAsString(Map.of("assetCode", code, "name", "Audited pump", "siteId", siteId,
                "category", "PUMP", "criticality", "HIGH"));
        long assetId = json.readTree(postJson(supervisor, "/api/v1/assets", body)
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString()).get("id").asLong();

        Map<String, Object> event = only("ASSET_CREATED", "ASSET", assetId);
        assertThat(event.get("actor_id")).isEqualTo(supervisor.getId());
        assertThat((String) event.get("details")).contains(code);

        long before = auditCount();
        postJson(supervisor, "/api/v1/assets", body).andExpect(status().isConflict());
        assertThat(auditCount()).as("a failed mutation leaves no audit row").isEqualTo(before);
    }

    @Test
    void workOrderLifecycleRecordsWhoDidEachStep() throws Exception {
        Asset asset = newAsset();
        String body = json.writeValueAsString(Map.of("assetId", asset.getId(), "type", "CORRECTIVE",
                "priority", "HIGH", "description", "Audited vibration check", "dueDate", today.plusDays(3).toString(),
                "assigneeId", tech.getId()));
        long id = json.readTree(postJson(supervisor, "/api/v1/work-orders", body)
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString()).get("id").asLong();
        action(tech, id, "start", "{\"version\":1}").andExpect(status().isOk());
        action(tech, id, "complete", "{\"completionNotes\":\"Re-aligned\",\"version\":2}").andExpect(status().isOk());
        action(supervisor, id, "verify", "{\"version\":3}").andExpect(status().isOk());

        List<Map<String, Object>> events = jdbc.queryForList("""
                SELECT action, actor_id, details FROM audit_events
                WHERE entity_type = 'WORK_ORDER' AND entity_id = ? ORDER BY id""", id);
        assertThat(events).extracting(e -> e.get("action"))
                .containsExactly("WORK_ORDER_CREATED", "WORK_ORDER_STARTED", "WORK_ORDER_COMPLETED",
                        "WORK_ORDER_VERIFIED");
        assertThat(events).extracting(e -> e.get("actor_id"))
                .containsExactly(supervisor.getId(), tech.getId(), tech.getId(), supervisor.getId());
        assertThat(events.get(1).get("details")).isEqualTo("{\"from\":\"ASSIGNED\",\"to\":\"IN_PROGRESS\"}");

        long before = auditCount();
        action(tech, id, "start", "{\"version\":4}").andExpect(status().isConflict());
        assertThat(auditCount()).isEqualTo(before);
    }

    @Test
    void scheduledGenerationIsAuditedWithoutAHumanActor() throws Exception {
        Asset asset = newAsset();
        jdbc.update("""
                INSERT INTO maintenance_plans (asset_id, title, interval_days, next_due_date, priority, active, created_by,
                    created_at, updated_at, version)
                VALUES (?, 'Audited plan', 30, ?, 'LOW', TRUE, ?, UTC_TIMESTAMP(6), UTC_TIMESTAMP(6), 0)""",
                asset.getId(), today, supervisor.getId());
        long planId = jdbc.queryForObject("SELECT LAST_INSERT_ID()", Long.class);

        plans.generateAllDue(); // what the scheduled job runs: no user in the security context

        long orderId = jdbc.queryForObject("SELECT id FROM work_orders WHERE plan_id = ?", Long.class, planId);
        Map<String, Object> event = only("WORK_ORDER_GENERATED", "WORK_ORDER", orderId);
        assertThat(event.get("actor_id")).isNull();
        assertThat((String) event.get("details")).contains("\"planId\":" + planId).contains(today.toString());
    }

    @Test
    void signInsAreAuditedButTypedUserNamesAreNotStored() throws Exception {
        User account = newUser(Role.TECHNICIAN);
        mvc.perform(formLogin("/login").user(account.getEmail()).password(PASSWORD));
        mvc.perform(formLogin("/login").user(account.getEmail()).password("wrong-password-here"));
        String typo = "my-password-typed-as-username-" + System.nanoTime();
        mvc.perform(formLogin("/login").user(typo).password("whatever-password"));

        List<Map<String, Object>> mine = jdbc.queryForList("""
                SELECT action, actor_id, details FROM audit_events WHERE entity_type = 'USER' AND entity_id = ?
                AND action LIKE 'LOGIN%' ORDER BY id""", account.getId());
        assertThat(mine).extracting(e -> e.get("action")).containsExactly("LOGIN_SUCCEEDED", "LOGIN_FAILED");
        assertThat(mine).extracting(e -> e.get("actor_id")).containsOnly(account.getId());
        assertThat((String) mine.get(1).get("details")).contains("BadCredentialsException");

        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM audit_events WHERE details LIKE ?", Long.class,
                "%" + typo + "%")).isZero();
        Map<String, Object> unknown = jdbc.queryForMap("""
                SELECT actor_id, entity_id, details FROM audit_events WHERE action = 'LOGIN_FAILED'
                ORDER BY id DESC LIMIT 1""");
        assertThat(unknown.get("actor_id")).isNull();
        assertThat(unknown.get("entity_id")).isNull();
        assertThat((String) unknown.get("details")).contains("\"account\":\"unknown\"");
    }

    @Test
    void theAuditLogIsReadOnlyAndForAdminsOnly() throws Exception {
        Asset asset = assetCreatedBy(supervisor);
        mvc.perform(get("/api/v1/audit-events").param("entityType", "ASSET")
                        .param("entityId", asset.getId().toString()).with(user(admin)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.content[0].action").value("ASSET_CREATED"))
                .andExpect(jsonPath("$.content[0].actorId").value(supervisor.getId()))
                .andExpect(jsonPath("$.content[0].actorEmail").value(supervisor.getUsername()));
        mvc.perform(get("/admin/audit").param("entityType", "ASSET").with(user(admin))).andExpect(status().isOk());

        mvc.perform(get("/api/v1/audit-events").with(user(supervisor))).andExpect(status().isForbidden());
        mvc.perform(get("/admin/audit").with(user(supervisor))).andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/audit-events")).andExpect(status().isUnauthorized());
        mvc.perform(post("/api/v1/audit-events").with(user(admin)).with(csrf())
                .contentType(MediaType.APPLICATION_JSON).content("{}")).andExpect(status().isMethodNotAllowed());
        mvc.perform(delete("/api/v1/audit-events").with(user(admin)).with(csrf()))
                .andExpect(status().isMethodNotAllowed());
        mvc.perform(get("/api/v1/audit-events").param("action", "NOT_AN_ACTION").with(user(admin)))
                .andExpect(status().isBadRequest());
    }

    // ---- helpers ------------------------------------------------------------------------------

    private Asset assetCreatedBy(AppUserPrincipal who) throws Exception {
        String body = json.writeValueAsString(Map.of("assetCode", uniqueAssetCode(), "name", "Audited pump",
                "siteId", newSite().getId(), "category", "PUMP", "criticality", "LOW"));
        long id = json.readTree(postJson(who, "/api/v1/assets", body).andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString()).get("id").asLong();
        return assetRepository.findById(id).orElseThrow();
    }

    private Map<String, Object> only(String action, String entityType, long entityId) {
        List<Map<String, Object>> rows = jdbc.queryForList("""
                SELECT actor_id, details, occurred_at FROM audit_events
                WHERE action = ? AND entity_type = ? AND entity_id = ?""", action, entityType, entityId);
        assertThat(rows).as(action + " events for " + entityType + " " + entityId).hasSize(1);
        assertThat(rows.get(0).get("occurred_at")).isNotNull();
        return rows.get(0);
    }

    private long auditCount() {
        return jdbc.queryForObject("SELECT COUNT(*) FROM audit_events", Long.class);
    }

    private ResultActions postJson(AppUserPrincipal who, String url, String body) throws Exception {
        return mvc.perform(post(url).with(user(who)).with(csrf()).contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private ResultActions action(AppUserPrincipal who, long id, String action, String body) throws Exception {
        return postJson(who, "/api/v1/work-orders/" + id + "/" + action, body);
    }
}
