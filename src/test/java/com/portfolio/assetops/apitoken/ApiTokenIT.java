package com.portfolio.assetops.apitoken;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.portfolio.assetops.IntegrationTestSupport;
import com.portfolio.assetops.asset.Asset;
import com.portfolio.assetops.asset.Site;
import com.portfolio.assetops.security.AppUserPrincipal;
import com.portfolio.assetops.user.Role;
import com.portfolio.assetops.user.User;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/**
 * Phase 7 gate for scoped API access: tokens are issued once and stored only as digests, each scope
 * opens only its endpoints, the owner's role and account status still apply, and an invalid token is
 * never rescued by a session.
 */
class ApiTokenIT extends IntegrationTestSupport {

    private static final Pattern TOKEN = Pattern.compile("aop_[A-Za-z0-9_-]{43}");

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    ObjectMapper json;

    User supervisorUser;
    AppUserPrincipal supervisor;
    Site site;

    @BeforeEach
    void setUp() {
        supervisorUser = newUser(Role.SUPERVISOR);
        supervisor = principal(supervisorUser);
        site = newSite();
    }

    // ---- issuing ------------------------------------------------------------------------------

    @Test
    void tokenIsShownOnceAndOnlyItsDigestIsStored() throws Exception {
        String page = mvc.perform(post("/api-tokens").with(user(supervisor)).with(csrf())
                        .param("name", "Monthly report").param("scopes", "REPORTS_READ").param("expiresInDays", "30"))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, containsString("no-store")))
                .andExpect(content().string(containsString("cannot be shown again")))
                .andReturn().getResponse().getContentAsString();
        String token = extractToken(page);

        Map<String, Object> row = jdbc.queryForMap(
                "SELECT token_hash, token_hint, scopes, user_id FROM api_tokens WHERE user_id = ?", supervisorUser.getId());
        assertThat(row.get("token_hash")).isEqualTo(ApiTokenService.digest(token)).isNotEqualTo(token);
        assertThat(row.get("token_hint")).isEqualTo(token.substring(token.length() - 4));
        assertThat(row.get("scopes")).isEqualTo("reports:read");
        // The secret appears in no table: not in the token row and not in the audit trail.
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM api_tokens WHERE token_hash = ? OR token_hint = ?",
                Long.class, token, token)).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM audit_events WHERE details LIKE ?", Long.class,
                "%" + token.substring(4, 20) + "%")).isZero();
        assertThat(jdbc.queryForObject("""
                SELECT COUNT(*) FROM audit_events WHERE action = 'API_TOKEN_CREATED' AND actor_id = ?""",
                Long.class, supervisorUser.getId())).isEqualTo(1);

        // The list page shows the hint, never the token.
        mvc.perform(get("/api-tokens").with(user(supervisor)))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Monthly report")))
                .andExpect(content().string(org.hamcrest.Matchers.not(containsString(token))));
    }

    @Test
    void formRejectsMissingScopesAndOutOfRangeExpiry() throws Exception {
        mvc.perform(post("/api-tokens").with(user(supervisor)).with(csrf())
                        .param("name", "x").param("expiresInDays", "30"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("choose at least one scope")));
        mvc.perform(post("/api-tokens").with(user(supervisor)).with(csrf())
                        .param("name", "x").param("scopes", "ASSETS_READ").param("expiresInDays", "3650"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Please correct the highlighted fields")));
        assertThat(countTokens(supervisorUser)).isZero();
    }

    @Test
    void techniciansCannotManageTokens() throws Exception {
        AppUserPrincipal tech = principal(newUser(Role.TECHNICIAN));
        mvc.perform(get("/api-tokens").with(user(tech))).andExpect(status().isForbidden());
        mvc.perform(post("/api-tokens").with(user(tech)).with(csrf())
                .param("name", "x").param("scopes", "ASSETS_READ").param("expiresInDays", "30"))
                .andExpect(status().isForbidden());
    }

    @Test
    void activeTokensPerUserAreLimited() throws Exception {
        for (int i = 0; i < ApiTokenService.MAX_ACTIVE_PER_USER; i++) {
            issue(supervisor, "ASSETS_READ");
        }
        mvc.perform(post("/api-tokens").with(user(supervisor)).with(csrf())
                        .param("name", "one too many").param("scopes", "ASSETS_READ").param("expiresInDays", "7"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("revoke one you no longer use")));
        assertThat(countTokens(supervisorUser)).isEqualTo(ApiTokenService.MAX_ACTIVE_PER_USER);
    }

    // ---- scopes -------------------------------------------------------------------------------

    @Test
    void reportsReadTokenReadsReportsAndNothingElse() throws Exception {
        String token = issue(supervisor, "REPORTS_READ");

        mvc.perform(bearer(get("/api/v1/reports/summary"), token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.activeAssets").isNumber());
        mvc.perform(bearer(get("/api/v1/reports/trend"), token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.days.length()").value(30));
        mvc.perform(bearer(get("/api/v1/reports/work-orders.pdf"), token))
                .andExpect(status().isOk())
                .andExpect(content().contentType("application/pdf"));
        mvc.perform(bearer(get("/api/v1/reports/work-orders.csv"), token))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith("text/csv"));
        mvc.perform(bearer(get("/api/v1/me"), token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.email").value(supervisorUser.getEmail()));

        // Outside its scope, including endpoints the owner could use in a browser.
        for (String path : List.of("/api/v1/assets", "/api/v1/sites", "/api/v1/work-orders",
                "/api/v1/maintenance-plans", "/api/v1/inspections", "/api/v1/no-such-endpoint")) {
            mvc.perform(bearer(get(path), token))
                    .andExpect(status().isForbidden())
                    .andExpect(header().string(HttpHeaders.WWW_AUTHENTICATE, "Bearer error=\"insufficient_scope\""))
                    .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON));
        }
        mvc.perform(bearer(post("/api/v1/assets"), token).contentType(MediaType.APPLICATION_JSON)
                        .content(assetJson(uniqueAssetCode())))
                .andExpect(status().isForbidden());
    }

    @Test
    void adminTokenNeverReachesTheAuditLogOrUserAdministration() throws Exception {
        AppUserPrincipal admin = principal(newUser(Role.ADMIN));
        String token = issue(admin, "REPORTS_READ", "ASSETS_READ", "ASSETS_WRITE");
        mvc.perform(bearer(get("/api/v1/audit-events"), token)).andExpect(status().isForbidden());
        // Token requests never reach browser pages either: without a session they are sent to the login page.
        mvc.perform(bearer(get("/admin/users"), token)).andExpect(status().is3xxRedirection());
        mvc.perform(bearer(get("/assets"), token)).andExpect(status().is3xxRedirection());
    }

    @Test
    void writeTokenCreatesAssetsWithoutCsrfAndTheAuditNamesOwnerAndToken() throws Exception {
        String token = issue(supervisor, "ASSETS_READ", "ASSETS_WRITE");
        long tokenId = latestTokenId(supervisorUser);
        String code = uniqueAssetCode();

        mvc.perform(bearer(get("/api/v1/sites"), token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.code == '" + site.getCode() + "')].id").value(site.getId().intValue()));

        JsonNode created = json.readTree(mvc.perform(bearer(post("/api/v1/assets"), token)
                        .contentType(MediaType.APPLICATION_JSON).content(assetJson(code)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.assetCode").value(code))
                .andExpect(request().sessionAttributeDoesNotExist("SPRING_SECURITY_CONTEXT"))
                .andReturn().getResponse().getContentAsString());
        long assetId = created.get("id").asLong();

        mvc.perform(bearer(get("/api/v1/assets/" + assetId), token)).andExpect(status().isOk());
        mvc.perform(bearer(get("/api/v1/assets").param("q", code), token))
                .andExpect(jsonPath("$.totalElements").value(1));

        Map<String, Object> event = jdbc.queryForMap("""
                SELECT actor_id, details FROM audit_events WHERE action = 'ASSET_CREATED' AND entity_id = ?""", assetId);
        assertThat(((Number) event.get("actor_id")).longValue()).isEqualTo(supervisorUser.getId());
        assertThat((String) event.get("details")).contains("\"via\":\"API token #" + tokenId + "\"");

        // Write scope covers creation only: updates and retirement stay browser actions.
        mvc.perform(bearer(patch("/api/v1/assets/" + assetId), token).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"RETIRED\",\"version\":0}"))
                .andExpect(status().isForbidden());
        Asset unchanged = assetRepository.findById(assetId).orElseThrow();
        assertThat(unchanged.getStatus().name()).isEqualTo("ACTIVE");

        // Duplicates and invalid input get the same problem responses as session callers.
        mvc.perform(bearer(post("/api/v1/assets"), token).contentType(MediaType.APPLICATION_JSON).content(assetJson(code)))
                .andExpect(status().isConflict());
        mvc.perform(bearer(post("/api/v1/assets"), token).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"assetCode\":\"!\",\"name\":\"\",\"siteId\":" + site.getId() + "}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors").exists());
    }

    // ---- owner's role and status still apply --------------------------------------------------

    @Test
    void ownerDemotedToTechnicianLosesManagerOnlyEndpointsAtOnce() throws Exception {
        String token = issue(supervisor, "REPORTS_READ", "ASSETS_READ", "ASSETS_WRITE");
        jdbc.update("UPDATE users SET role = 'TECHNICIAN' WHERE id = ?", supervisorUser.getId());

        mvc.perform(bearer(get("/api/v1/reports/summary"), token)).andExpect(status().isForbidden());
        mvc.perform(bearer(post("/api/v1/assets"), token).contentType(MediaType.APPLICATION_JSON)
                .content(assetJson(uniqueAssetCode()))).andExpect(status().isForbidden());
        // Reading assets is something technicians may do, so that still works.
        mvc.perform(bearer(get("/api/v1/assets"), token)).andExpect(status().isOk());
    }

    @Test
    void disabledOwnerExpiredAndRevokedTokensAreRejected() throws Exception {
        String disabled = issue(supervisor, "REPORTS_READ");
        jdbc.update("UPDATE users SET enabled = FALSE WHERE id = ?", supervisorUser.getId());
        expectInvalid(disabled);
        jdbc.update("UPDATE users SET enabled = TRUE WHERE id = ?", supervisorUser.getId());
        mvc.perform(bearer(get("/api/v1/reports/summary"), disabled)).andExpect(status().isOk());

        String expiring = issue(supervisor, "REPORTS_READ");
        jdbc.update("UPDATE api_tokens SET expires_at = ? WHERE id = ?",
                java.sql.Timestamp.from(java.time.Instant.now().minusSeconds(1)), latestTokenId(supervisorUser));
        expectInvalid(expiring);

        String revoked = issue(supervisor, "REPORTS_READ");
        long revokedId = latestTokenId(supervisorUser);
        mvc.perform(post("/api-tokens/" + revokedId + "/revoke").with(user(supervisor)).with(csrf()))
                .andExpect(redirectedUrl("/api-tokens"));
        expectInvalid(revoked);
        // Revoking twice is harmless and is audited once.
        mvc.perform(post("/api-tokens/" + revokedId + "/revoke").with(user(supervisor)).with(csrf()))
                .andExpect(redirectedUrl("/api-tokens"));
        assertThat(jdbc.queryForObject("""
                SELECT COUNT(*) FROM audit_events WHERE action = 'API_TOKEN_REVOKED' AND entity_id = ?""",
                Long.class, revokedId)).isEqualTo(1);
    }

    @Test
    void malformedUnknownAndAlteredTokensAreRejected() throws Exception {
        String token = issue(supervisor, "REPORTS_READ");
        char last = token.charAt(token.length() - 1);
        String altered = token.substring(0, token.length() - 1) + (last == 'A' ? 'B' : 'A');
        for (String bad : List.of("", "not-a-token", "aop_short", altered, token + "x", token.substring(4))) {
            expectInvalid(bad);
        }
        // The scheme name is case-insensitive (RFC 7235).
        mvc.perform(get("/api/v1/reports/summary").header(HttpHeaders.AUTHORIZATION, "bearer " + token))
                .andExpect(status().isOk());
    }

    @Test
    void anInvalidTokenIsNotRescuedByAValidSession() throws Exception {
        mvc.perform(get("/api/v1/reports/summary").with(user(supervisor))
                        .header(HttpHeaders.AUTHORIZATION, "Bearer aop_" + "x".repeat(43)))
                .andExpect(status().isUnauthorized());
        // Session API calls are unchanged: they still need a CSRF token to write.
        mvc.perform(post("/api/v1/assets").with(user(supervisor)).contentType(MediaType.APPLICATION_JSON)
                        .content(assetJson(uniqueAssetCode())))
                .andExpect(status().isForbidden());
    }

    @Test
    void lastUseIsRecorded() throws Exception {
        String token = issue(supervisor, "REPORTS_READ");
        long id = latestTokenId(supervisorUser);
        assertThat(jdbc.queryForObject("SELECT last_used_at FROM api_tokens WHERE id = ?", Object.class, id)).isNull();
        mvc.perform(bearer(get("/api/v1/me"), token)).andExpect(status().isOk());
        assertThat(jdbc.queryForObject("SELECT last_used_at FROM api_tokens WHERE id = ?", Object.class, id)).isNotNull();
    }

    // ---- visibility -----------------------------------------------------------------------------

    @Test
    void supervisorsSeeAndRevokeOnlyTheirOwnTokensWhileAdminsManageAll() throws Exception {
        issue(supervisor, "REPORTS_READ");
        long mine = latestTokenId(supervisorUser);
        User otherUser = newUser(Role.SUPERVISOR);
        AppUserPrincipal other = principal(otherUser);
        AppUserPrincipal admin = principal(newUser(Role.ADMIN));

        mvc.perform(post("/api-tokens/" + mine + "/revoke").with(user(other)).with(csrf()))
                .andExpect(status().isNotFound());
        mvc.perform(get("/api-tokens").with(user(other)))
                .andExpect(content().string(org.hamcrest.Matchers.not(containsString(supervisorUser.getDisplayName()
                        + "</td>"))))
                .andExpect(content().string(containsString("No tokens yet")));

        mvc.perform(get("/api-tokens").with(user(admin)))
                .andExpect(content().string(containsString("Owner")));
        mvc.perform(post("/api-tokens/" + mine + "/revoke").with(user(admin)).with(csrf()))
                .andExpect(redirectedUrl("/api-tokens"));
        Map<String, Object> row = jdbc.queryForMap("SELECT revoked_at, revoked_by FROM api_tokens WHERE id = ?", mine);
        assertThat(row.get("revoked_at")).isNotNull();
        assertThat(((Number) row.get("revoked_by")).longValue()).isEqualTo(admin.getId());
    }

    // ---- helpers --------------------------------------------------------------------------------

    private String issue(AppUserPrincipal owner, String... scopes) throws Exception {
        MockHttpServletRequestBuilder request = post("/api-tokens").with(user(owner)).with(csrf())
                .param("name", "IT token").param("expiresInDays", "30")
                .param("scopes", Arrays.copyOf(scopes, scopes.length));
        return extractToken(mvc.perform(request).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString());
    }

    private static String extractToken(String page) {
        Matcher m = TOKEN.matcher(page);
        assertThat(m.find()).as("token on the page").isTrue();
        return m.group();
    }

    private static MockHttpServletRequestBuilder bearer(MockHttpServletRequestBuilder request, String token) {
        return request.header(HttpHeaders.AUTHORIZATION, "Bearer " + token);
    }

    private void expectInvalid(String token) throws Exception {
        mvc.perform(bearer(get("/api/v1/reports/summary"), token))
                .andExpect(status().isUnauthorized())
                .andExpect(header().string(HttpHeaders.WWW_AUTHENTICATE, "Bearer error=\"invalid_token\""))
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(401));
    }

    private long latestTokenId(User owner) {
        return jdbc.queryForObject("SELECT MAX(id) FROM api_tokens WHERE user_id = ?", Long.class, owner.getId());
    }

    private long countTokens(User owner) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM api_tokens WHERE user_id = ?", Long.class, owner.getId());
    }

    private String assetJson(String code) {
        return """
                {"assetCode":"%s","name":"Imported pump","siteId":%d,"category":"PUMP","criticality":"LOW"}"""
                .formatted(code, site.getId());
    }
}
