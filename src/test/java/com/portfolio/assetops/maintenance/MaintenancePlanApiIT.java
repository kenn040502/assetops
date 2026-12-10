package com.portfolio.assetops.maintenance;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.portfolio.assetops.IntegrationTestSupport;
import com.portfolio.assetops.asset.Asset;
import com.portfolio.assetops.security.AppUserPrincipal;
import com.portfolio.assetops.user.Role;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.ResultActions;

/**
 * Phase 4 gate, part 1: generating the same maintenance occurrence twice, or concurrently, produces
 * exactly one work order. Also covers catch-up, plan validation and permissions.
 */
class MaintenancePlanApiIT extends IntegrationTestSupport {

    private static final ZoneId BUSINESS_ZONE = ZoneId.of("Asia/Kuching");

    @Autowired
    ObjectMapper json;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    MaintenancePlanService service;

    AppUserPrincipal supervisor;
    AppUserPrincipal tech;
    Asset asset;
    LocalDate today;

    @BeforeEach
    void setUp() {
        supervisor = principal(newUser(Role.SUPERVISOR));
        tech = principal(newUser(Role.TECHNICIAN));
        asset = newAsset();
        today = LocalDate.now(BUSINESS_ZONE);
    }

    // ---- create, update, validation ------------------------------------------------------------

    @Test
    void createReadAndList() throws Exception {
        JsonNode plan = createPlan(30, today.plusDays(20));

        assertThat(plan.get("active").asBoolean()).isTrue();
        assertThat(plan.get("dueSoon").asBoolean()).isFalse(); // 20 days out, horizon is 7
        mvc.perform(get("/api/v1/maintenance-plans/{id}", plan.get("id").asLong()).with(user(tech)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.assetCode").value(asset.getAssetCode()))
                .andExpect(jsonPath("$.intervalDays").value(30));
        mvc.perform(get("/api/v1/maintenance-plans").param("assetId", asset.getId().toString()).with(user(tech)))
                .andExpect(jsonPath("$.totalElements").value(1));
    }

    @Test
    void validationRejectsBadPlans() throws Exception {
        postPlan(supervisor, body(asset.getId(), 0, today))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors.intervalDays").exists());
        postPlan(supervisor, body(asset.getId(), 3651, today)).andExpect(status().isBadRequest());
        postPlan(supervisor, body(asset.getId(), 30, today.minusDays(1)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors.nextDueDate").value("must not be in the past"));
        postPlan(supervisor, "{\"assetId\":%d,\"title\":\" \",\"intervalDays\":7,\"nextDueDate\":\"%s\",\"priority\":\"LOW\"}"
                .formatted(asset.getId(), today))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors.title").exists());

        jdbc.update("UPDATE assets SET status = 'RETIRED' WHERE id = ?", asset.getId());
        postPlan(supervisor, body(asset.getId(), 30, today))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors.assetId").exists());
    }

    @Test
    void databaseRejectsNonPositiveIntervals() {
        long id = createPlanQuietly(30, today.plusDays(1));
        assertThatThrownBy(() -> jdbc.update("UPDATE maintenance_plans SET interval_days = 0 WHERE id = ?", id))
                .hasMessageContaining("ck_maintenance_plans_interval");
    }

    @Test
    void techniciansCannotCreateEditOrGenerate() throws Exception {
        long id = createPlanQuietly(30, today);

        postPlan(tech, body(asset.getId(), 30, today)).andExpect(status().isForbidden());
        mvc.perform(patch("/api/v1/maintenance-plans/{id}", id).with(user(tech)).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"intervalDays\":10,\"version\":0}"))
                .andExpect(status().isForbidden());
        generate(tech, id).andExpect(status().isForbidden());
        assertThat(orderCount(id)).isZero();
    }

    @Test
    void patchUpdatesWithOptimisticLocking() throws Exception {
        long id = createPlanQuietly(30, today.plusDays(10));

        patchPlan(id, "{\"intervalDays\":14,\"priority\":\"HIGH\",\"version\":0}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.intervalDays").value(14))
                .andExpect(jsonPath("$.priority").value("HIGH"))
                .andExpect(jsonPath("$.version").value(1));
        patchPlan(id, "{\"intervalDays\":21,\"version\":0}").andExpect(status().isConflict());
        patchPlan(id, "{\"nextDueDate\":\"%s\",\"version\":1}".formatted(today.minusDays(3)))
                .andExpect(status().isBadRequest());
    }

    // ---- generation: idempotency and concurrency ----------------------------------------------

    @Test
    void generatesTheDueOccurrenceOnceAndAdvancesThePlan() throws Exception {
        long id = createPlanQuietly(30, today);

        generate(supervisor, id)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.occurrences.length()").value(1))
                .andExpect(jsonPath("$.occurrences[0].scheduledFor").value(today.toString()))
                .andExpect(jsonPath("$.occurrences[0].created").value(true))
                .andExpect(jsonPath("$.nextDueDate").value(today.plusDays(30).toString()))
                .andExpect(jsonPath("$.limitReached").value(false));
        // Second call: nothing new is due.
        generate(supervisor, id)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.occurrences.length()").value(0));

        assertThat(orderCount(id)).isEqualTo(1);
        Long orderId = jdbc.queryForObject("SELECT id FROM work_orders WHERE plan_id = ?", Long.class, id);
        mvc.perform(get("/api/v1/work-orders/{id}", orderId).with(user(supervisor)))
                .andExpect(jsonPath("$.type").value("PREVENTIVE"))
                .andExpect(jsonPath("$.status").value("OPEN"))
                .andExpect(jsonPath("$.dueDate").value(today.toString()))
                .andExpect(jsonPath("$.planId").value(id))
                .andExpect(jsonPath("$.scheduledFor").value(today.toString()))
                .andExpect(jsonPath("$.description").value("Lubricate bearings\n\nGrease DE and NDE bearings."))
                .andExpect(jsonPath("$.createdById").value(supervisor.getId()));
    }

    @Test
    void concurrentManualAndScheduledGenerationCreateExactlyOneOrder() throws Exception {
        long id = createPlanQuietly(30, today);

        int threads = 6;
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        List<Future<String>> results = new ArrayList<>();
        try {
            for (int i = 0; i < threads; i++) {
                // Half the callers use the API as a supervisor, half run the nightly job directly.
                Callable<String> call = i % 2 == 0
                        ? () -> {
                            start.await();
                            return "api " + generate(supervisor, id).andReturn().getResponse().getStatus();
                        }
                        : () -> {
                            start.await();
                            service.generateAllDue();
                            return "job ok";
                        };
                results.add(pool.submit(call));
            }
            start.countDown();
            for (Future<String> r : results) {
                assertThat(r.get(60, TimeUnit.SECONDS)).isIn("api 200", "job ok");
            }
        } finally {
            pool.shutdownNow();
        }
        assertThat(orderCount(id)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT next_due_date FROM maintenance_plans WHERE id = ?", LocalDate.class, id))
                .isEqualTo(today.plusDays(30));
    }

    @Test
    void movingThePlanBackToAGeneratedDateDoesNotDuplicateTheOrder() throws Exception {
        long id = createPlanQuietly(30, today);
        generate(supervisor, id).andExpect(status().isOk());

        patchPlan(id, "{\"nextDueDate\":\"%s\",\"version\":1}".formatted(today)).andExpect(status().isOk());
        generate(supervisor, id)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.occurrences[0].scheduledFor").value(today.toString()))
                .andExpect(jsonPath("$.occurrences[0].created").value(false))
                .andExpect(jsonPath("$.nextDueDate").value(today.plusDays(30).toString()));

        assertThat(orderCount(id)).isEqualTo(1);
    }

    @Test
    void uniqueKeyRejectsADuplicateOccurrenceEvenOutsideTheService() throws Exception {
        long id = createPlanQuietly(30, today);
        generate(supervisor, id).andExpect(status().isOk());

        assertThatThrownBy(() -> jdbc.update("""
                INSERT INTO work_orders (asset_id, plan_id, scheduled_for, created_by, type, priority, status,
                    description, due_date, created_at, updated_at, version)
                VALUES (?, ?, ?, NULL, 'PREVENTIVE', 'LOW', 'OPEN', 'dup', ?, NOW(6), NOW(6), 0)""",
                asset.getId(), id, today, today))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("uk_work_orders_plan_occurrence");
    }

    @Test
    void missedOccurrencesAreCaughtUpInBatches() throws Exception {
        long id = createPlanQuietly(7, today);
        // Simulate a plan that the job has not seen for 100 days.
        jdbc.update("UPDATE maintenance_plans SET next_due_date = ? WHERE id = ?", today.minusDays(100), id);

        // Occurrences today-100, -93, …, -2, +5 are inside the 7-day horizon: 16 in total. Limit is 12 per run.
        generate(supervisor, id)
                .andExpect(jsonPath("$.occurrences.length()").value(12))
                .andExpect(jsonPath("$.limitReached").value(true))
                .andExpect(jsonPath("$.nextDueDate").value(today.minusDays(16).toString()));
        generate(supervisor, id)
                .andExpect(jsonPath("$.occurrences.length()").value(4))
                .andExpect(jsonPath("$.limitReached").value(false))
                .andExpect(jsonPath("$.nextDueDate").value(today.plusDays(12).toString()));
        generate(supervisor, id).andExpect(jsonPath("$.occurrences.length()").value(0));

        assertThat(orderCount(id)).isEqualTo(16);
        assertThat(jdbc.queryForObject(
                "SELECT COUNT(DISTINCT scheduled_for) FROM work_orders WHERE plan_id = ?", Integer.class, id))
                .isEqualTo(16);
        // Past occurrences are real, overdue work.
        mvc.perform(get("/api/v1/work-orders").param("planId", String.valueOf(id)).param("overdue", "true")
                        .param("size", "100").with(user(supervisor)))
                .andExpect(jsonPath("$.totalElements").value(15));
    }

    @Test
    void inactivePlansAndRetiredAssetsDoNotGenerate() throws Exception {
        long id = createPlanQuietly(30, today);
        patchPlan(id, "{\"active\":false,\"version\":0}").andExpect(status().isOk());

        generate(supervisor, id)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.detail").value("Inactive plans do not generate work orders"));
        service.generateAllDue();
        assertThat(orderCount(id)).isZero();

        long other = createPlanQuietly(30, today);
        jdbc.update("UPDATE assets SET status = 'RETIRED' WHERE id = ?", asset.getId());
        generate(supervisor, other).andExpect(status().isConflict());
        assertThat(orderCount(other)).isZero();
    }

    @Test
    void nightlyJobCreatesOrdersWithoutAHumanCreator() throws Exception {
        long id = createPlanQuietly(30, today.plusDays(7)); // last day of the horizon
        long later = createPlanQuietly(30, today.plusDays(8)); // just outside it

        service.generateAllDue();
        service.generateAllDue();

        assertThat(orderCount(id)).isEqualTo(1);
        assertThat(orderCount(later)).isZero();
        Long orderId = jdbc.queryForObject("SELECT id FROM work_orders WHERE plan_id = ?", Long.class, id);
        mvc.perform(get("/api/v1/work-orders/{id}", orderId).with(user(supervisor)))
                .andExpect(jsonPath("$.createdById").doesNotExist())
                .andExpect(jsonPath("$.createdByName").value("Maintenance scheduler"))
                .andExpect(jsonPath("$.history[0].actorName").value("Maintenance scheduler"));
    }

    @Test
    void unknownPlanIs404() throws Exception {
        generate(supervisor, 999_999_999L).andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/maintenance-plans/{id}", 999_999_999L).with(user(tech)))
                .andExpect(status().isNotFound());
    }

    // ---- helpers ------------------------------------------------------------------------------

    private int orderCount(long planId) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM work_orders WHERE plan_id = ?", Integer.class, planId);
    }

    private JsonNode createPlan(int interval, LocalDate next) throws Exception {
        String response = postPlan(supervisor, body(asset.getId(), interval, next))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        return json.readTree(response);
    }

    private long createPlanQuietly(int interval, LocalDate next) {
        try {
            return createPlan(interval, next).get("id").asLong();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private ResultActions postPlan(AppUserPrincipal who, String content) throws Exception {
        return mvc.perform(post("/api/v1/maintenance-plans").with(user(who)).with(csrf())
                .contentType(MediaType.APPLICATION_JSON).content(content));
    }

    private ResultActions patchPlan(long id, String content) throws Exception {
        return mvc.perform(patch("/api/v1/maintenance-plans/{id}", id).with(user(supervisor)).with(csrf())
                .contentType(MediaType.APPLICATION_JSON).content(content));
    }

    private ResultActions generate(AppUserPrincipal who, long id) throws Exception {
        return mvc.perform(post("/api/v1/maintenance-plans/{id}/generate", id).with(user(who)).with(csrf()));
    }

    private String body(long assetId, int interval, LocalDate next) throws Exception {
        return json.writeValueAsString(json.createObjectNode().put("assetId", assetId)
                .put("title", "Lubricate bearings").put("instructions", "Grease DE and NDE bearings.")
                .put("intervalDays", interval).put("nextDueDate", next.toString()).put("priority", "MEDIUM"));
    }
}
