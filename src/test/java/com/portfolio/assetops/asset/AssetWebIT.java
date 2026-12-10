package com.portfolio.assetops.asset;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrlPattern;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.portfolio.assetops.IntegrationTestSupport;
import com.portfolio.assetops.security.AppUserPrincipal;
import com.portfolio.assetops.user.Role;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** Browser flows for the asset register: forms, permissions, retirement confirmation, filtering. */
class AssetWebIT extends IntegrationTestSupport {

    @Autowired
    AssetRepository assets;

    AppUserPrincipal supervisor;
    AppUserPrincipal technician;
    Site site;

    @BeforeEach
    void setUp() {
        supervisor = principal(newUser(Role.SUPERVISOR));
        technician = principal(newUser(Role.TECHNICIAN));
        site = newSite();
    }

    @Test
    void supervisorCreatesAssetThroughTheFormAndSeesItsDetailPage() throws Exception {
        String code = uniqueAssetCode();

        String location = mvc.perform(post("/assets").with(user(supervisor)).with(csrf())
                        .param("assetCode", code).param("name", "Lube oil pump")
                        .param("siteId", site.getId().toString())
                        .param("category", "PUMP").param("criticality", "HIGH")
                        .param("commissionedOn", "2020-02-29"))
                .andExpect(redirectedUrlPattern("/assets/*"))
                .andReturn().getResponse().getRedirectedUrl();

        mvc.perform(get(location).with(user(supervisor)))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString(code)))
                .andExpect(content().string(containsString("Lube oil pump")))
                .andExpect(content().string(containsString("29 Feb 2020")));
        assertThat(assets.existsByAssetCode(code)).isTrue();
    }

    @Test
    void duplicateCodeIsShownAsAFieldErrorAndNotPersistedTwice() throws Exception {
        String code = uniqueAssetCode();
        createViaForm(code);

        mvc.perform(post("/assets").with(user(supervisor)).with(csrf())
                        .param("assetCode", code.toLowerCase()).param("name", "Duplicate")
                        .param("siteId", site.getId().toString())
                        .param("category", "PUMP").param("criticality", "LOW"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("An asset with this code already exists")));

        assertThat(assets.findAll()).filteredOn(a -> a.getAssetCode().equals(code)).hasSize(1);
    }

    @Test
    void techniciansCanBrowseButNotOpenFormsOrPostChanges() throws Exception {
        long id = createViaForm(uniqueAssetCode());

        mvc.perform(get("/assets").with(user(technician)))
                .andExpect(status().isOk())
                .andExpect(content().string(not(containsString("New asset"))));
        mvc.perform(get("/assets/{id}", id).with(user(technician)))
                .andExpect(status().isOk())
                .andExpect(content().string(not(containsString("/edit"))));

        mvc.perform(get("/assets/new").with(user(technician))).andExpect(status().isForbidden());
        mvc.perform(get("/assets/{id}/edit", id).with(user(technician))).andExpect(status().isForbidden());
        mvc.perform(get("/assets/{id}/retire", id).with(user(technician))).andExpect(status().isForbidden());

        String code = uniqueAssetCode();
        mvc.perform(post("/assets").with(user(technician)).with(csrf())
                        .param("assetCode", code).param("name", "Sneaky").param("siteId", site.getId().toString())
                        .param("category", "PUMP").param("criticality", "LOW"))
                .andExpect(status().isForbidden());
        mvc.perform(post("/assets/{id}/retire", id).with(user(technician)).with(csrf()).param("version", "0"))
                .andExpect(status().isForbidden());

        assertThat(assets.existsByAssetCode(code)).isFalse();
        assertThat(assets.findById(id).orElseThrow().getStatus()).isEqualTo(AssetStatus.ACTIVE);
    }

    @Test
    void editFormUpdatesAssetAndRejectsStaleSubmission() throws Exception {
        long id = createViaForm(uniqueAssetCode());

        mvc.perform(post("/assets/{id}", id).with(user(supervisor)).with(csrf())
                        .param("name", "Renamed").param("siteId", site.getId().toString())
                        .param("category", "PUMP").param("criticality", "CRITICAL")
                        .param("status", "OUT_OF_SERVICE").param("version", "0"))
                .andExpect(redirectedUrl("/assets/" + id));

        Asset updated = assets.findById(id).orElseThrow();
        assertThat(updated.getName()).isEqualTo("Renamed");
        assertThat(updated.getStatus()).isEqualTo(AssetStatus.OUT_OF_SERVICE);

        mvc.perform(post("/assets/{id}", id).with(user(supervisor)).with(csrf())
                        .param("name", "Stale").param("siteId", site.getId().toString())
                        .param("category", "PUMP").param("criticality", "LOW")
                        .param("status", "ACTIVE").param("version", "0"))
                .andExpect(status().isConflict());
        assertThat(assets.findById(id).orElseThrow().getName()).isEqualTo("Renamed");
    }

    @Test
    void retirementRequiresConfirmationAndMakesTheAssetReadOnly() throws Exception {
        long id = createViaForm(uniqueAssetCode());

        mvc.perform(get("/assets/{id}/retire", id).with(user(supervisor)))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("This cannot be undone")));

        mvc.perform(post("/assets/{id}/retire", id).with(user(supervisor)).with(csrf()).param("version", "0"))
                .andExpect(redirectedUrl("/assets/" + id));

        assertThat(assets.findById(id).orElseThrow().getStatus()).isEqualTo(AssetStatus.RETIRED);
        mvc.perform(get("/assets/{id}", id).with(user(supervisor)))
                .andExpect(content().string(containsString("This asset is retired")))
                .andExpect(content().string(not(containsString("/edit"))));
        mvc.perform(get("/assets/{id}/edit", id).with(user(supervisor))).andExpect(status().isConflict());
    }

    @Test
    void listFiltersAndPaginationLinksKeepTheFilters() throws Exception {
        for (int i = 1; i <= 3; i++) {
            createViaForm("WEB-" + site.getCode() + "-" + i);
        }

        mvc.perform(get("/assets").param("siteId", site.getId().toString()).param("size", "2")
                        .with(user(technician)))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("3 asset(s) match your filters")))
                .andExpect(content().string(containsString("Page 1 of 2")))
                .andExpect(content().string(containsString(
                        "href=\"/assets?siteId=" + site.getId() + "&amp;size=2&amp;page=1\"")));

        mvc.perform(get("/assets").param("q", "no-such-asset-" + site.getCode()).with(user(technician)))
                .andExpect(content().string(containsString("No assets match these filters")));
    }

    @Test
    void unparseableFilterValuesAreIgnoredButOversizedPagesAre400() throws Exception {
        mvc.perform(get("/assets").param("status", "BOGUS").with(user(technician)))
                .andExpect(status().isOk());
        mvc.perform(get("/assets").param("size", "500").with(user(technician)))
                .andExpect(status().isBadRequest());
    }

    @Test
    void sitesAreManagedBySupervisorsOnly() throws Exception {
        mvc.perform(get("/sites").with(user(technician))).andExpect(status().isForbidden());

        String code = "WS" + site.getCode().substring(1, 7);
        mvc.perform(post("/sites").with(user(supervisor)).with(csrf()).param("code", code).param("name", "Web site"))
                .andExpect(redirectedUrl("/sites"));
        mvc.perform(post("/sites").with(user(supervisor)).with(csrf())
                        .param("code", code.toLowerCase()).param("name", "Duplicate"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("A site with this code already exists")));
        assertThat(siteRepository.findAll()).filteredOn(s -> s.getCode().equals(code)).hasSize(1);
    }

    private long createViaForm(String code) throws Exception {
        String location = mvc.perform(post("/assets").with(user(supervisor)).with(csrf())
                        .param("assetCode", code).param("name", "Pump " + code)
                        .param("siteId", site.getId().toString())
                        .param("category", "PUMP").param("criticality", "MEDIUM"))
                .andExpect(redirectedUrlPattern("/assets/*"))
                .andReturn().getResponse().getRedirectedUrl();
        return Long.parseLong(location.substring(location.lastIndexOf('/') + 1));
    }
}
