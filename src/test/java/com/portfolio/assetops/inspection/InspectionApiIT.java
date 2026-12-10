package com.portfolio.assetops.inspection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.endsWith;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.portfolio.assetops.IntegrationTestSupport;
import com.portfolio.assetops.asset.Asset;
import com.portfolio.assetops.security.AppUserPrincipal;
import com.portfolio.assetops.user.Role;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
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

/** Phase 4 gate, part 2: a failed inspection creates at most one corrective work order. */
class InspectionApiIT extends IntegrationTestSupport {

    private static final ZoneId BUSINESS_ZONE = ZoneId.of("Asia/Kuching");

    @Autowired
    ObjectMapper json;

    @Autowired
    JdbcTemplate jdbc;

    AppUserPrincipal supervisor;
    AppUserPrincipal tech;
    Asset asset;
    String due;

    @BeforeEach
    void setUp() {
        supervisor = principal(newUser(Role.SUPERVISOR));
        tech = principal(newUser(Role.TECHNICIAN));
        asset = newAsset();
        due = LocalDate.now(BUSINESS_ZONE).plusDays(5).toString();
    }

    // ---- recording ----------------------------------------------------------------------------

    @Test
    void technicianRecordsAnInspectionAsThemselves() throws Exception {
        String at = LocalDateTime.now(BUSINESS_ZONE).minusHours(2).truncatedTo(ChronoUnit.MINUTES).toString();

        record(tech, "{\"assetId\":%d,\"outcome\":\"PASS\",\"notes\":\"All good\",\"inspectedAt\":\"%s\"}"
                .formatted(asset.getId(), at))
                .andExpect(status().isCreated())
                .andExpect(header().string("Location", containsString("/api/v1/inspections/")))
                .andExpect(jsonPath("$.inspectorId").value(tech.getId()))
                .andExpect(jsonPath("$.outcome").value("PASS"))
                .andExpect(jsonPath("$.awaitingCorrection").value(false))
                // Local business time 2 hours ago, stored as UTC (Kuching is UTC+8).
                .andExpect(jsonPath("$.inspectedAt").value(
                        LocalDateTime.parse(at).atZone(BUSINESS_ZONE).toInstant().toString()));
    }

    @Test
    void inspectedAtDefaultsToNow() throws Exception {
        JsonNode created = recordFail("Crack in base plate weld");
        assertThat(created.get("inspectedAt").asText()).isNotBlank();
        assertThat(created.get("awaitingCorrection").asBoolean()).isTrue();
    }

    @Test
    void recordValidation() throws Exception {
        record(tech, "{\"assetId\":%d,\"outcome\":\"FAIL\",\"notes\":\"  \"}".formatted(asset.getId()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors.notes").value("are required when the inspection fails"));
        record(tech, "{\"assetId\":%d}".formatted(asset.getId()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors.outcome").exists());
        String future = LocalDateTime.now(BUSINESS_ZONE).plusHours(2).truncatedTo(ChronoUnit.MINUTES).toString();
        record(tech, "{\"assetId\":%d,\"outcome\":\"PASS\",\"inspectedAt\":\"%s\"}".formatted(asset.getId(), future))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors.inspectedAt").value("must not be in the future"));
        record(tech, "{\"assetId\":999999999,\"outcome\":\"PASS\"}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors.assetId").value("unknown asset"));

        jdbc.update("UPDATE assets SET status = 'RETIRED' WHERE id = ?", asset.getId());
        record(tech, "{\"assetId\":%d,\"outcome\":\"PASS\"}".formatted(asset.getId()))
                .andExpect(status().isBadRequest());
        assertThat(inspectionCount()).isZero();
    }

    // ---- corrective orders --------------------------------------------------------------------

    @Test
    void failedInspectionRaisesOneCorrectiveOrder() throws Exception {
        JsonNode inspection = recordFail("Coupling guard loose");
        long id = inspection.get("id").asLong();

        String response = corrective(supervisor, id,
                "{\"priority\":\"URGENT\",\"dueDate\":\"%s\",\"assigneeId\":%d,\"version\":0}".formatted(due, tech.getId()))
                .andExpect(status().isCreated())
                .andExpect(header().string("Location", containsString("/api/v1/work-orders/")))
                .andExpect(jsonPath("$.type").value("CORRECTIVE"))
                .andExpect(jsonPath("$.priority").value("URGENT"))
                .andExpect(jsonPath("$.status").value("ASSIGNED"))
                .andExpect(jsonPath("$.assetId").value(asset.getId()))
                .andExpect(jsonPath("$.description")
                        .value("Corrective action for failed inspection #" + id + ": Coupling guard loose"))
                .andReturn().getResponse().getContentAsString();
        long orderId = json.readTree(response).get("id").asLong();

        mvc.perform(get("/api/v1/inspections/{id}", id).with(user(tech)))
                .andExpect(jsonPath("$.correctiveOrderId").value(orderId))
                .andExpect(jsonPath("$.awaitingCorrection").value(false));

        // Repeating the action, with the current version, is refused and creates nothing.
        corrective(supervisor, id, "{\"dueDate\":\"%s\",\"version\":1}".formatted(due))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.detail", endsWith("already has corrective work order #" + orderId)));
        assertThat(orderCountForAsset()).isEqualTo(1);
    }

    @Test
    void concurrentCorrectiveRequestsCreateExactlyOneOrder() throws Exception {
        long id = recordFail("Gland packing weeping").get("id").asLong();

        int threads = 5;
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        List<Future<Integer>> results = new ArrayList<>();
        try {
            for (int i = 0; i < threads; i++) {
                results.add(pool.submit(() -> {
                    start.await();
                    return corrective(supervisor, id, "{\"dueDate\":\"%s\",\"version\":0}".formatted(due))
                            .andReturn().getResponse().getStatus();
                }));
            }
            start.countDown();
            List<Integer> statuses = new ArrayList<>();
            for (Future<Integer> r : results) {
                statuses.add(r.get(60, TimeUnit.SECONDS));
            }
            assertThat(statuses).containsExactlyInAnyOrder(201, 409, 409, 409, 409);
        } finally {
            pool.shutdownNow();
        }
        assertThat(orderCountForAsset()).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT corrective_order_id FROM inspections WHERE id = ?", Long.class, id))
                .isNotNull();
    }

    @Test
    void onlyFailuresCanBeCorrected() throws Exception {
        long id = record(tech, "{\"assetId\":%d,\"outcome\":\"PASS\"}".formatted(asset.getId()))
                .andReturn().getResponse().getContentAsString().transform(this::id);

        corrective(supervisor, id, "{\"dueDate\":\"%s\",\"version\":0}".formatted(due))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.detail").value("Only failed inspections can raise a corrective work order"));
        assertThat(orderCountForAsset()).isZero();
    }

    @Test
    void invalidCorrectiveRequestLeavesTheInspectionAwaitingCorrection() throws Exception {
        long id = recordFail("Corrosion on flange bolts").get("id").asLong();

        corrective(supervisor, id, "{\"dueDate\":\"2000-01-01\",\"version\":0}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors.dueDate").value("must not be in the past"));
        corrective(supervisor, id, "{\"dueDate\":\"%s\",\"version\":7}".formatted(due))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.title").value("Version conflict"));

        assertThat(orderCountForAsset()).isZero();
        mvc.perform(get("/api/v1/inspections/{id}", id).with(user(supervisor)))
                .andExpect(jsonPath("$.awaitingCorrection").value(true));
    }

    @Test
    void techniciansRecordButCannotRaiseCorrectiveOrders() throws Exception {
        long id = recordFail("Loose terminal in junction box").get("id").asLong();

        corrective(tech, id, "{\"dueDate\":\"%s\",\"version\":0}".formatted(due)).andExpect(status().isForbidden());
        corrective(supervisor, 999_999_999L, "{\"dueDate\":\"%s\",\"version\":0}".formatted(due))
                .andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/inspections")).andExpect(status().isUnauthorized());
    }

    @Test
    void listFilters() throws Exception {
        recordFail("Leak at drain valve");
        long corrected = recordFail("Missing guard").get("id").asLong();
        corrective(supervisor, corrected, "{\"dueDate\":\"%s\",\"version\":0}".formatted(due))
                .andExpect(status().isCreated());
        record(tech, "{\"assetId\":%d,\"outcome\":\"NOT_APPLICABLE\"}".formatted(asset.getId()))
                .andExpect(status().isCreated());

        String assetId = asset.getId().toString();
        mvc.perform(get("/api/v1/inspections").param("assetId", assetId).with(user(tech)))
                .andExpect(jsonPath("$.totalElements").value(3));
        mvc.perform(get("/api/v1/inspections").param("assetId", assetId).param("outcome", "FAIL").with(user(tech)))
                .andExpect(jsonPath("$.totalElements").value(2));
        mvc.perform(get("/api/v1/inspections").param("assetId", assetId).param("awaitingCorrection", "true")
                        .with(user(tech)))
                .andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.content[0].notes").value("Leak at drain valve"));
        String today = LocalDate.now(BUSINESS_ZONE).toString();
        mvc.perform(get("/api/v1/inspections").param("assetId", assetId).param("from", today).param("to", today)
                        .with(user(tech)))
                .andExpect(jsonPath("$.totalElements").value(3));
        mvc.perform(get("/api/v1/inspections").param("assetId", assetId)
                        .param("to", LocalDate.now(BUSINESS_ZONE).minusDays(1).toString()).with(user(tech)))
                .andExpect(jsonPath("$.totalElements").value(0));
    }

    // ---- helpers ------------------------------------------------------------------------------

    private int inspectionCount() {
        return jdbc.queryForObject("SELECT COUNT(*) FROM inspections WHERE asset_id = ?", Integer.class, asset.getId());
    }

    private int orderCountForAsset() {
        return jdbc.queryForObject("SELECT COUNT(*) FROM work_orders WHERE asset_id = ?", Integer.class, asset.getId());
    }

    private long id(String body) {
        try {
            return json.readTree(body).get("id").asLong();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private JsonNode recordFail(String notes) throws Exception {
        String body = json.writeValueAsString(json.createObjectNode().put("assetId", asset.getId())
                .put("outcome", "FAIL").put("notes", notes));
        return json.readTree(record(tech, body).andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString());
    }

    private ResultActions record(AppUserPrincipal who, String content) throws Exception {
        return mvc.perform(post("/api/v1/inspections").with(user(who)).with(csrf())
                .contentType(MediaType.APPLICATION_JSON).content(content));
    }

    private ResultActions corrective(AppUserPrincipal who, long id, String content) throws Exception {
        return mvc.perform(post("/api/v1/inspections/{id}/corrective-order", id).with(user(who)).with(csrf())
                .contentType(MediaType.APPLICATION_JSON).content(content));
    }
}
