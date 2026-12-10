package com.portfolio.assetops.asset;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.portfolio.assetops.IntegrationTestSupport;
import com.portfolio.assetops.asset.AssetDtos.AssetForm;
import com.portfolio.assetops.common.ConflictException;
import com.portfolio.assetops.security.AppUserPrincipal;
import com.portfolio.assetops.user.Role;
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
import org.springframework.http.MediaType;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

class AssetApiIT extends IntegrationTestSupport {

    @Autowired
    AssetRepository assets;

    @Autowired
    AssetService assetService;

    @Autowired
    ObjectMapper json;

    AppUserPrincipal supervisor;
    AppUserPrincipal technician;
    Site site;

    @BeforeEach
    void setUp() {
        supervisor = principal(newUser(Role.SUPERVISOR));
        technician = principal(newUser(Role.TECHNICIAN));
        site = newSite();
    }

    // ---- creation -------------------------------------------------------------------------

    @Test
    void supervisorCreatesAssetAnd201WithLocationIsReturned() throws Exception {
        String code = uniqueAssetCode();

        JsonNode body = read(createAs(supervisor, code.toLowerCase(), "Feed pump", "PUMP", "HIGH", null)
                .andExpect(status().isCreated())
                .andExpect(header().string("Location", containsString("/api/v1/assets/")))
                .andExpect(jsonPath("$.assetCode").value(code))  // stored in canonical upper case
                .andExpect(jsonPath("$.status").value("ACTIVE"))
                .andExpect(jsonPath("$.siteCode").value(site.getCode())));

        long id = body.get("id").asLong();
        Asset persisted = assets.findWithSiteById(id).orElseThrow();
        assertThat(persisted.getAssetCode()).isEqualTo(code);
        assertThat(persisted.getCriticality()).isEqualTo(Criticality.HIGH);
        assertThat(persisted.getSite().getId()).isEqualTo(site.getId());
    }

    @Test
    void locationHeaderPointsAtTheNewResource() throws Exception {
        var result = createAs(supervisor, uniqueAssetCode(), "Pump", "PUMP", "LOW", null)
                .andExpect(status().isCreated()).andReturn();
        long id = json.readTree(result.getResponse().getContentAsString()).get("id").asLong();

        assertThat(result.getResponse().getHeader("Location")).endsWith("/api/v1/assets/" + id);
        mvc.perform(get(result.getResponse().getHeader("Location")).with(user(technician)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(id));
    }

    @Test
    void duplicateCodeIsRejectedCaseInsensitivelyWithoutSecondRow() throws Exception {
        String code = uniqueAssetCode();
        createAs(supervisor, code, "Original", "PUMP", "LOW", null).andExpect(status().isCreated());

        createAs(supervisor, code.toLowerCase(), "Duplicate", "PUMP", "LOW", null)
                .andExpect(status().isConflict())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.detail").value("An asset with this code already exists"));

        assertThat(countByCode(code)).isEqualTo(1);
    }

    @Test
    void concurrentCreatesOfTheSameCodeProduceExactlyOneAsset() throws Exception {
        String code = uniqueAssetCode();
        int threads = 6;
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        List<Future<Boolean>> outcomes = new ArrayList<>();
        try {
            for (int i = 0; i < threads; i++) {
                Callable<Boolean> attempt = () -> {
                    SecurityContextHolder.getContext().setAuthentication(
                            UsernamePasswordAuthenticationToken.authenticated(supervisor, null, supervisor.getAuthorities()));
                    try {
                        start.await();
                        assetService.create(form(code));
                        return true;
                    } catch (ConflictException e) {
                        return false;
                    } finally {
                        SecurityContextHolder.clearContext();
                    }
                };
                outcomes.add(pool.submit(attempt));
            }
            start.countDown();
            int successes = 0;
            for (Future<Boolean> outcome : outcomes) {
                if (outcome.get(30, TimeUnit.SECONDS)) {
                    successes++;
                }
            }
            assertThat(successes).isEqualTo(1);
        } finally {
            pool.shutdownNow();
        }
        assertThat(countByCode(code)).isEqualTo(1);
    }

    @Test
    void invalidInputReturns400WithFieldErrors() throws Exception {
        mvc.perform(post("/api/v1/assets").with(user(supervisor)).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"assetCode\":\"bad code!\",\"name\":\"\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.errors.assetCode").exists())
                .andExpect(jsonPath("$.errors.name").exists())
                .andExpect(jsonPath("$.errors.siteId").exists())
                .andExpect(jsonPath("$.errors.category").exists())
                .andExpect(jsonPath("$.errors.criticality").exists());
    }

    @Test
    void unknownEnumValueIsA400NotA500() throws Exception {
        createAs(supervisor, uniqueAssetCode(), "Pump", "BANANA", "LOW", null)
                .andExpect(status().isBadRequest());
    }

    @Test
    void unknownSiteAndFutureCommissioningDateAre400() throws Exception {
        mvc.perform(post("/api/v1/assets").with(user(supervisor)).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body(uniqueAssetCode(), "Pump", "PUMP", "LOW", null, 987654321L)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors.siteId").value("unknown site"));

        createAs(supervisor, uniqueAssetCode(), "Pump", "PUMP", "LOW", "2999-01-01")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors.commissionedOn").value("must not be in the future"));
    }

    // ---- authorization ----------------------------------------------------------------------

    @Test
    void technicianCannotCreateAssetsAndNothingPersists() throws Exception {
        String code = uniqueAssetCode();

        createAs(technician, code, "Pump", "PUMP", "LOW", null)
                .andExpect(status().isForbidden())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));

        assertThat(countByCode(code)).isZero();
    }

    @Test
    void technicianCannotEditAssetsButCanReadThem() throws Exception {
        long id = createdId(uniqueAssetCode(), "Original name");

        mvc.perform(patch("/api/v1/assets/{id}", id).with(user(technician)).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"name\":\"Hacked\",\"version\":0}"))
                .andExpect(status().isForbidden());

        mvc.perform(get("/api/v1/assets/{id}", id).with(user(technician)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value("Original name"));
        mvc.perform(get("/api/v1/assets").param("siteId", site.getId().toString()).with(user(technician)))
                .andExpect(status().isOk());
    }

    @Test
    @WithMockUser(roles = "TECHNICIAN")
    void serviceLayerDeniesTechniciansIndependentlyOfUrlRules() {
        String code = uniqueAssetCode();
        assertThatThrownBy(() -> assetService.create(form(code))).isInstanceOf(AccessDeniedException.class);
        assertThat(countByCode(code)).isZero();
    }

    @Test
    void anonymousRequestsAre401AndMissingCsrfIs403() throws Exception {
        mvc.perform(get("/api/v1/assets")).andExpect(status().isUnauthorized());

        String code = uniqueAssetCode();
        mvc.perform(post("/api/v1/assets").with(user(supervisor))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body(code, "Pump", "PUMP", "LOW", null, site.getId())))
                .andExpect(status().isForbidden());
        assertThat(countByCode(code)).isZero();
    }

    @Test
    void missingAssetIs404Problem() throws Exception {
        mvc.perform(get("/api/v1/assets/{id}", 999_999_999L).with(user(technician)))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.status").value(404));
    }

    // ---- updates ----------------------------------------------------------------------------

    @Test
    void patchUpdatesOnlyProvidedFieldsAndBumpsVersion() throws Exception {
        long id = createdId(uniqueAssetCode(), "Before");

        mvc.perform(patch("/api/v1/assets/{id}", id).with(user(supervisor)).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"After\",\"criticality\":\"CRITICAL\",\"version\":0}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value("After"))
                .andExpect(jsonPath("$.criticality").value("CRITICAL"))
                .andExpect(jsonPath("$.category").value("PUMP"))
                .andExpect(jsonPath("$.version").value(1));
    }

    @Test
    void staleVersionIsRejectedWith409AndFirstWriteWins() throws Exception {
        long id = createdId(uniqueAssetCode(), "Before");
        String stale = "{\"name\":\"%s\",\"version\":0}";

        mvc.perform(patch("/api/v1/assets/{id}", id).with(user(supervisor)).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content(stale.formatted("First")))
                .andExpect(status().isOk());
        mvc.perform(patch("/api/v1/assets/{id}", id).with(user(supervisor)).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content(stale.formatted("Second")))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.title").value("Version conflict"));

        assertThat(assets.findById(id).orElseThrow().getName()).isEqualTo("First");
    }

    @Test
    void patchWithoutVersionIs400() throws Exception {
        long id = createdId(uniqueAssetCode(), "Before");

        mvc.perform(patch("/api/v1/assets/{id}", id).with(user(supervisor)).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"name\":\"No version\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors.version").exists());
    }

    @Test
    void retiredAssetIsReadOnly() throws Exception {
        long id = createdId(uniqueAssetCode(), "To retire");

        mvc.perform(patch("/api/v1/assets/{id}", id).with(user(supervisor)).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"status\":\"RETIRED\",\"version\":0}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("RETIRED"));

        mvc.perform(patch("/api/v1/assets/{id}", id).with(user(supervisor)).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"status\":\"ACTIVE\",\"version\":1}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.detail").value("Retired assets cannot be modified"));
    }

    // ---- search, filters, paging ------------------------------------------------------------

    @Test
    void filtersCombineAndAreScopedToTheRequestedSite() throws Exception {
        long pump = createdId("FLT-" + site.getCode() + "-P1", "Booster pump", "PUMP", "CRITICAL");
        createdId("FLT-" + site.getCode() + "-C1", "Air compressor", "COMPRESSOR", "LOW");
        long retired = createdId("FLT-" + site.getCode() + "-P2", "Old pump", "PUMP", "LOW");
        mvc.perform(patch("/api/v1/assets/{id}", retired).with(user(supervisor)).with(csrf())
                .contentType(MediaType.APPLICATION_JSON).content("{\"status\":\"RETIRED\",\"version\":0}"));

        String siteId = site.getId().toString();
        mvc.perform(get("/api/v1/assets").param("siteId", siteId).with(user(technician)))
                .andExpect(jsonPath("$.totalElements").value(3));
        mvc.perform(get("/api/v1/assets").param("siteId", siteId).param("category", "PUMP").with(user(technician)))
                .andExpect(jsonPath("$.totalElements").value(2));
        mvc.perform(get("/api/v1/assets").param("siteId", siteId).param("category", "PUMP")
                        .param("status", "ACTIVE").with(user(technician)))
                .andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.content[0].id").value(pump));
        mvc.perform(get("/api/v1/assets").param("siteId", siteId).param("criticality", "CRITICAL").with(user(technician)))
                .andExpect(jsonPath("$.totalElements").value(1));
        mvc.perform(get("/api/v1/assets").param("siteId", siteId).param("q", "compRESSor").with(user(technician)))
                .andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.content[0].category").value("COMPRESSOR"));
    }

    @Test
    void likeWildcardsInSearchTextAreMatchedLiterally() throws Exception {
        createdId(uniqueAssetCode(), "Plain pump");

        mvc.perform(get("/api/v1/assets").param("siteId", site.getId().toString()).param("q", "%")
                        .with(user(technician)))
                .andExpect(jsonPath("$.totalElements").value(0));
        mvc.perform(get("/api/v1/assets").param("siteId", site.getId().toString()).param("q", "_")
                        .with(user(technician)))
                .andExpect(jsonPath("$.totalElements").value(0));
    }

    @Test
    void paginationAndAllowlistedSorting() throws Exception {
        createdId("PG-" + site.getCode() + "-1", "Alpha");
        createdId("PG-" + site.getCode() + "-2", "Bravo");
        createdId("PG-" + site.getCode() + "-3", "Charlie");
        String siteId = site.getId().toString();

        mvc.perform(get("/api/v1/assets").param("siteId", siteId).param("size", "2").param("sort", "name,desc")
                        .with(user(technician)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.size").value(2))
                .andExpect(jsonPath("$.totalElements").value(3))
                .andExpect(jsonPath("$.totalPages").value(2))
                .andExpect(jsonPath("$.content[0].name").value("Charlie"))
                .andExpect(jsonPath("$.content[1].name").value("Bravo"));

        mvc.perform(get("/api/v1/assets").param("siteId", siteId).with(user(technician)))
                .andExpect(jsonPath("$.size").value(20));
    }

    @Test
    void pageSizeAboveMaximumAndUnknownSortFieldsAreRejected() throws Exception {
        mvc.perform(get("/api/v1/assets").param("size", "101").with(user(technician)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors.size").exists());
        mvc.perform(get("/api/v1/assets").param("sort", "site.name").with(user(technician)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors.sort").exists());
        mvc.perform(get("/api/v1/assets").param("status", "BOGUS").with(user(technician)))
                .andExpect(status().isBadRequest());
    }

    // ---- helpers ----------------------------------------------------------------------------

    private ResultActions createAs(AppUserPrincipal who, String code, String name, String category,
                                   String criticality, String commissionedOn) throws Exception {
        RequestPostProcessor auth = user(who);
        return mvc.perform(post("/api/v1/assets").with(auth).with(csrf())
                .contentType(MediaType.APPLICATION_JSON)
                .content(body(code, name, category, criticality, commissionedOn, site.getId())));
    }

    private long createdId(String code, String name) throws Exception {
        return createdId(code, name, "PUMP", "MEDIUM");
    }

    private long createdId(String code, String name, String category, String criticality) throws Exception {
        return read(createAs(supervisor, code, name, category, criticality, null).andExpect(status().isCreated()))
                .get("id").asLong();
    }

    private JsonNode read(ResultActions result) throws Exception {
        return json.readTree(result.andReturn().getResponse().getContentAsString());
    }

    private String body(String code, String name, String category, String criticality, String commissionedOn,
                        Long siteId) throws Exception {
        var node = json.createObjectNode()
                .put("assetCode", code).put("name", name).put("siteId", siteId)
                .put("category", category).put("criticality", criticality);
        if (commissionedOn != null) {
            node.put("commissionedOn", commissionedOn);
        }
        return json.writeValueAsString(node);
    }

    private AssetForm form(String code) {
        AssetForm form = new AssetForm();
        form.setAssetCode(code);
        form.setName("Concurrent pump");
        form.setSiteId(site.getId());
        form.setCategory(AssetCategory.PUMP);
        form.setCriticality(Criticality.MEDIUM);
        return form;
    }

    private long countByCode(String code) {
        return assets.findAll().stream().filter(a -> a.getAssetCode().equalsIgnoreCase(code)).count();
    }
}
