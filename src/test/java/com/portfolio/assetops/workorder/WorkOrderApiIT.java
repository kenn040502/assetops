package com.portfolio.assetops.workorder;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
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
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.ResultActions;

/** Phase 3 gate: full lifecycle, invalid transitions rejected, cross-user access rejected. */
class WorkOrderApiIT extends IntegrationTestSupport {

    private static final String DUE = LocalDate.now(ZoneId.of("Asia/Kuching")).plusDays(7).toString();

    @Autowired
    ObjectMapper json;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    WorkOrderRepository orders;

    AppUserPrincipal admin;
    AppUserPrincipal supervisor;
    AppUserPrincipal tech1;
    AppUserPrincipal tech2;
    Asset asset;

    @BeforeEach
    void setUp() {
        admin = principal(newUser(Role.ADMIN));
        supervisor = principal(newUser(Role.SUPERVISOR));
        tech1 = principal(newUser(Role.TECHNICIAN));
        tech2 = principal(newUser(Role.TECHNICIAN));
        asset = newAsset();
    }

    // ---- full lifecycle -----------------------------------------------------------------------

    @Test
    void fullLifecycleFromCreationToVerification() throws Exception {
        long id = create(supervisor, null).get("id").asLong();

        action(supervisor, id, "assign", "{\"assigneeId\":%d,\"version\":0}".formatted(tech1.getId()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ASSIGNED"))
                .andExpect(jsonPath("$.assigneeId").value(tech1.getId()));
        action(tech1, id, "start", "{\"version\":1}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("IN_PROGRESS"))
                .andExpect(jsonPath("$.startedAt").exists());
        action(tech1, id, "complete", "{\"completionNotes\":\"Realigned coupling; vibration 2.1 mm/s\",\"version\":2}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("COMPLETED"))
                .andExpect(jsonPath("$.completedAt").exists());
        action(supervisor, id, "verify", "{\"version\":3}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("VERIFIED"))
                .andExpect(jsonPath("$.verifiedById").value(supervisor.getId()))
                .andExpect(jsonPath("$.verifiedAt").exists());

        mvc.perform(get("/api/v1/work-orders/{id}", id).with(user(supervisor)))
                .andExpect(jsonPath("$.history.length()").value(5))
                .andExpect(jsonPath("$.history[0].action").value("CREATED"))
                .andExpect(jsonPath("$.history[3].note").value("Realigned coupling; vibration 2.1 mm/s"))
                .andExpect(jsonPath("$.history[4].action").value("VERIFIED"));

        WorkOrder stored = orders.findById(id).orElseThrow();
        assertThat(stored.getStatus()).isEqualTo(WorkOrderStatus.VERIFIED);
        assertThat(stored.getCompletionNotes()).isEqualTo("Realigned coupling; vibration 2.1 mm/s");
    }

    @Test
    void creatingWithAnAssigneeAssignsImmediately() throws Exception {
        JsonNode created = create(supervisor, tech1.getId());

        assertThat(created.get("status").asText()).isEqualTo("ASSIGNED");
        assertThat(created.get("assigneeId").asLong()).isEqualTo(tech1.getId());
        assertThat(created.get("overdue").asBoolean()).isFalse();
    }

    // ---- invalid transitions and input --------------------------------------------------------

    @Test
    void completingAnOpenOrderIs409EvenWithNotes() throws Exception {
        long id = create(supervisor, tech1.getId()).get("id").asLong(); // ASSIGNED, not started

        action(tech1, id, "complete", "{\"completionNotes\":\"done\",\"version\":1}")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.detail").value("Cannot complete a work order that is assigned"));
    }

    @Test
    void completingInProgressWorkWithoutNotesIs400() throws Exception {
        long id = startedBy(tech1);

        action(tech1, id, "complete", "{\"completionNotes\":\"   \",\"version\":2}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors.completionNotes").value("is required"));
        assertThat(orders.findById(id).orElseThrow().getStatus()).isEqualTo(WorkOrderStatus.IN_PROGRESS);
    }

    @Test
    void invalidTransitionsAreRejectedWith409() throws Exception {
        long id = startedBy(tech1); // IN_PROGRESS, version 2

        action(supervisor, id, "cancel", "{\"reason\":\"no longer needed\",\"version\":2}")
                .andExpect(status().isConflict());
        action(supervisor, id, "verify", "{\"version\":2}").andExpect(status().isConflict());
        action(supervisor, id, "reopen", "{\"reason\":\"x\",\"version\":2}").andExpect(status().isConflict());
        action(supervisor, id, "assign", "{\"assigneeId\":%d,\"version\":2}".formatted(tech2.getId()))
                .andExpect(status().isConflict());
        action(tech1, id, "start", "{\"version\":2}").andExpect(status().isConflict());

        assertThat(orders.findById(id).orElseThrow().getStatus()).isEqualTo(WorkOrderStatus.IN_PROGRESS);
    }

    @Test
    void cancelRequiresAReasonAndOnlyWorksBeforeWorkStarts() throws Exception {
        long id = create(supervisor, null).get("id").asLong();

        action(supervisor, id, "cancel", "{\"reason\":\"\",\"version\":0}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors.reason").exists());
        action(supervisor, id, "cancel", "{\"reason\":\"Raised against wrong asset\",\"version\":0}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CANCELLED"))
                .andExpect(jsonPath("$.statusReason").value("Raised against wrong asset"));
        action(supervisor, id, "assign", "{\"assigneeId\":%d,\"version\":1}".formatted(tech1.getId()))
                .andExpect(status().isConflict());
    }

    @Test
    void reopenReturnsCompletedWorkToTheTechnicianAndKeepsTheOldNotesInHistory() throws Exception {
        long id = startedBy(tech1);
        action(tech1, id, "complete", "{\"completionNotes\":\"Tightened gland\",\"version\":2}");

        action(supervisor, id, "reopen", "{\"reason\":\"Still leaking\",\"version\":3}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ASSIGNED"))
                .andExpect(jsonPath("$.assigneeId").value(tech1.getId()))
                .andExpect(jsonPath("$.completionNotes").doesNotExist())
                .andExpect(jsonPath("$.statusReason").value("Still leaking"));

        mvc.perform(get("/api/v1/work-orders/{id}", id).with(user(tech1)))
                .andExpect(jsonPath("$.history[-1].action").value("REOPENED"))
                .andExpect(jsonPath("$.history[-1].note")
                        .value("Still leaking\nPrevious completion notes: Tightened gland"));

        // The technician can go round the loop again.
        action(tech1, id, "start", "{\"version\":4}").andExpect(status().isOk());
        action(tech1, id, "complete", "{\"completionNotes\":\"Replaced seal\",\"version\":5}")
                .andExpect(jsonPath("$.status").value("COMPLETED"));
    }

    @Test
    void verifiedWorkCannotBeReopenedOrCancelled() throws Exception {
        long id = startedBy(tech1);
        action(tech1, id, "complete", "{\"completionNotes\":\"ok\",\"version\":2}");
        action(supervisor, id, "verify", "{\"version\":3}").andExpect(status().isOk());

        action(supervisor, id, "reopen", "{\"reason\":\"x\",\"version\":4}").andExpect(status().isConflict());
        action(supervisor, id, "cancel", "{\"reason\":\"x\",\"version\":4}").andExpect(status().isConflict());
    }

    @Test
    void assigneeMustBeAnEnabledTechnician() throws Exception {
        long id = create(supervisor, null).get("id").asLong();
        long disabledTech = newDisabledUser(Role.TECHNICIAN).getId();

        action(supervisor, id, "assign", "{\"assigneeId\":%d,\"version\":0}".formatted(supervisor.getId()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors.assigneeId").value("must be an enabled technician"));
        action(supervisor, id, "assign", "{\"assigneeId\":%d,\"version\":0}".formatted(disabledTech))
                .andExpect(status().isBadRequest());
    }

    @Test
    void createValidation() throws Exception {
        postCreate(supervisor, "{\"assetId\":%d,\"type\":\"CORRECTIVE\",\"priority\":\"HIGH\",\"description\":\"\"}"
                .formatted(asset.getId()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors.description").exists())
                .andExpect(jsonPath("$.errors.dueDate").exists());
        postCreate(supervisor, body(asset.getId(), "2000-01-01", null))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors.dueDate").value("must not be in the past"));

        jdbc.update("UPDATE assets SET status = 'RETIRED' WHERE id = ?", asset.getId());
        postCreate(supervisor, body(asset.getId(), DUE, null))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors.assetId").exists());
    }

    // ---- authorization ------------------------------------------------------------------------

    @Test
    void rolesAreEnforcedPerAction() throws Exception {
        postCreate(tech1, body(asset.getId(), DUE, null)).andExpect(status().isForbidden());

        long id = create(supervisor, tech1.getId()).get("id").asLong();
        action(tech1, id, "assign", "{\"assigneeId\":%d,\"version\":1}".formatted(tech1.getId()))
                .andExpect(status().isForbidden());
        // Spec: supervisors and admins do not start or complete work themselves.
        action(supervisor, id, "start", "{\"version\":1}").andExpect(status().isForbidden());
        action(admin, id, "start", "{\"version\":1}").andExpect(status().isForbidden());

        action(tech1, id, "start", "{\"version\":1}").andExpect(status().isOk());
        action(admin, id, "complete", "{\"completionNotes\":\"x\",\"version\":2}").andExpect(status().isForbidden());
        action(tech1, id, "complete", "{\"completionNotes\":\"x\",\"version\":2}").andExpect(status().isOk());
        action(tech1, id, "verify", "{\"version\":3}").andExpect(status().isForbidden());
        action(admin, id, "verify", "{\"version\":3}").andExpect(status().isOk());
    }

    @Test
    void technicianCannotSeeOrTouchAnotherTechniciansOrderAndGets404() throws Exception {
        long id = create(supervisor, tech1.getId()).get("id").asLong();

        mvc.perform(get("/api/v1/work-orders/{id}", id).with(user(tech2)))
                .andExpect(status().isNotFound());
        action(tech2, id, "start", "{\"version\":1}").andExpect(status().isNotFound());
        assertThat(orders.findById(id).orElseThrow().getStatus()).isEqualTo(WorkOrderStatus.ASSIGNED);

        // The 404 is indistinguishable from a truly missing order.
        String missing = mvc.perform(get("/api/v1/work-orders/{id}", 999_999_999L).with(user(tech2)))
                .andReturn().getResponse().getContentAsString();
        String foreign = mvc.perform(get("/api/v1/work-orders/{id}", id).with(user(tech2)))
                .andReturn().getResponse().getContentAsString();
        assertThat(json.readTree(foreign).get("title")).isEqualTo(json.readTree(missing).get("title"));
    }

    @Test
    void technicianListsOnlyTheirOwnWorkEvenWhenAskingForSomeoneElses() throws Exception {
        long mine = create(supervisor, tech2.getId()).get("id").asLong();
        create(supervisor, tech1.getId());

        mvc.perform(get("/api/v1/work-orders").param("assetId", asset.getId().toString())
                        .param("assigneeId", String.valueOf(tech1.getId())).with(user(tech2)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.content[0].id").value(mine));

        mvc.perform(get("/api/v1/work-orders").param("assetId", asset.getId().toString()).with(user(supervisor)))
                .andExpect(jsonPath("$.totalElements").value(2));
    }

    @Test
    void unauthenticatedIs401AndMissingCsrfIs403() throws Exception {
        mvc.perform(get("/api/v1/work-orders")).andExpect(status().isUnauthorized());
        mvc.perform(post("/api/v1/work-orders").with(user(supervisor))
                        .contentType(MediaType.APPLICATION_JSON).content(body(asset.getId(), DUE, null)))
                .andExpect(status().isForbidden());
    }

    // ---- concurrency and versions -------------------------------------------------------------

    @Test
    void staleVersionIsRejected() throws Exception {
        long id = create(supervisor, null).get("id").asLong();
        action(supervisor, id, "assign", "{\"assigneeId\":%d,\"version\":0}".formatted(tech1.getId()))
                .andExpect(status().isOk());

        action(supervisor, id, "assign", "{\"assigneeId\":%d,\"version\":0}".formatted(tech2.getId()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.title").value("Version conflict"));
        assertThat(orders.findDetailedById(id).orElseThrow().getAssignee().getId()).isEqualTo(tech1.getId());
    }

    @Test
    void concurrentVerificationsOfTheSameOrderSucceedExactlyOnce() throws Exception {
        long id = startedBy(tech1);
        action(tech1, id, "complete", "{\"completionNotes\":\"done\",\"version\":2}").andExpect(status().isOk());

        int threads = 4;
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        List<Future<String>> results = new ArrayList<>();
        try {
            for (int i = 0; i < threads; i++) {
                results.add(pool.submit(() -> {
                    start.await();
                    var response = action(supervisor, id, "verify", "{\"version\":3}").andReturn().getResponse();
                    return response.getStatus() + " " + json.readTree(response.getContentAsString())
                            .path("title").asText("ok");
                }));
            }
            start.countDown();
            List<String> outcomes = new ArrayList<>();
            for (Future<String> r : results) {
                outcomes.add(r.get(30, TimeUnit.SECONDS));
            }
            // Losers must fail on the version check, not as deadlock victims.
            assertThat(outcomes).containsExactlyInAnyOrder("200 ok", "409 Version conflict",
                    "409 Version conflict", "409 Version conflict");
        } finally {
            pool.shutdownNow();
        }
        Integer verifiedEvents = jdbc.queryForObject(
                "SELECT COUNT(*) FROM work_order_events WHERE work_order_id = ? AND action = 'VERIFIED'",
                Integer.class, id);
        assertThat(verifiedEvents).isEqualTo(1);
    }

    // ---- overdue ------------------------------------------------------------------------------

    @Test
    void overdueIsDerivedAndFilterable() throws Exception {
        long late = create(supervisor, tech1.getId()).get("id").asLong();
        long onTime = create(supervisor, tech1.getId()).get("id").asLong();
        long closedLate = create(supervisor, null).get("id").asLong();
        action(supervisor, closedLate, "cancel", "{\"reason\":\"n/a\",\"version\":0}");
        // Due dates in the past cannot be created through the API; age the rows directly.
        jdbc.update("UPDATE work_orders SET due_date = '2020-01-01' WHERE id IN (?, ?)", late, closedLate);

        mvc.perform(get("/api/v1/work-orders/{id}", late).with(user(supervisor)))
                .andExpect(jsonPath("$.overdue").value(true));
        mvc.perform(get("/api/v1/work-orders/{id}", closedLate).with(user(supervisor)))
                .andExpect(jsonPath("$.overdue").value(false));
        mvc.perform(get("/api/v1/work-orders").param("assetId", asset.getId().toString())
                        .param("overdue", "true").with(user(supervisor)))
                .andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.content[0].id").value(late));
        mvc.perform(get("/api/v1/work-orders").param("assetId", asset.getId().toString())
                        .param("active", "true").with(user(supervisor)))
                .andExpect(jsonPath("$.totalElements").value(2));
        assertThat(onTime).isPositive();
    }

    // ---- helpers ------------------------------------------------------------------------------

    private long startedBy(AppUserPrincipal tech) throws Exception {
        long id = create(supervisor, tech.getId()).get("id").asLong();
        action(tech, id, "start", "{\"version\":1}").andExpect(status().isOk());
        return id;
    }

    private JsonNode create(AppUserPrincipal who, Long assigneeId) throws Exception {
        String response = postCreate(who, body(asset.getId(), DUE, assigneeId))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        return json.readTree(response);
    }

    private ResultActions postCreate(AppUserPrincipal who, String content) throws Exception {
        return mvc.perform(post("/api/v1/work-orders").with(user(who)).with(csrf())
                .contentType(MediaType.APPLICATION_JSON).content(content));
    }

    private ResultActions action(AppUserPrincipal who, long id, String action, String content) throws Exception {
        return mvc.perform(post("/api/v1/work-orders/{id}/{action}", id, action).with(user(who)).with(csrf())
                .contentType(MediaType.APPLICATION_JSON).content(content));
    }

    private String body(long assetId, String due, Long assigneeId) throws Exception {
        var node = json.createObjectNode().put("assetId", assetId).put("type", "CORRECTIVE")
                .put("priority", "HIGH").put("description", "Inspect abnormal pump vibration").put("dueDate", due);
        if (assigneeId != null) {
            node.put("assigneeId", assigneeId);
        }
        return json.writeValueAsString(node);
    }
}
