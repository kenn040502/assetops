package com.portfolio.assetops.workorder;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.flash;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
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
import org.springframework.http.MediaType;

/** Browser workflow through the HTML forms, including flash feedback and role-specific pages. */
class WorkOrderWebIT extends IntegrationTestSupport {

    private static final String DUE = LocalDate.now(ZoneId.of("Asia/Kuching")).plusDays(3).toString();

    @Autowired
    WorkOrderRepository orders;

    AppUserPrincipal supervisor;
    AppUserPrincipal tech1;
    AppUserPrincipal tech2;
    Asset asset;

    @BeforeEach
    void setUp() {
        supervisor = principal(newUser(Role.SUPERVISOR));
        tech1 = principal(newUser(Role.TECHNICIAN));
        tech2 = principal(newUser(Role.TECHNICIAN));
        asset = newAsset();
    }

    @Test
    void completeWorkflowThroughTheForms() throws Exception {
        mvc.perform(get("/work-orders/new").param("assetId", asset.getId().toString()).with(user(supervisor)))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString(asset.getAssetCode())));

        String location = mvc.perform(post("/work-orders").with(user(supervisor)).with(csrf())
                        .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                        .param("assetId", asset.getId().toString()).param("type", "CORRECTIVE")
                        .param("priority", "URGENT").param("description", "Seal leak at discharge flange")
                        .param("dueDate", DUE))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrlPattern("/work-orders/*"))
                .andExpect(flash().attribute("success", containsString("created")))
                .andReturn().getResponse().getRedirectedUrl();
        long id = Long.parseLong(location.substring(location.lastIndexOf('/') + 1));

        form(supervisor, id, "assign", "assigneeId", String.valueOf(tech1.getId()), 0)
                .andExpect(flash().attributeExists("success"));

        // The technician sees it in their queue, with only their own actions offered.
        mvc.perform(get("/my-work").with(user(tech1)))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Seal leak at discharge flange")));
        mvc.perform(get("/work-orders/{id}", id).with(user(tech1)))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("/work-orders/" + id + "/start")))
                .andExpect(content().string(not(containsString("/work-orders/" + id + "/verify"))));

        form(tech1, id, "start", null, null, 1).andExpect(flash().attributeExists("success"));

        // Completing without notes is refused with feedback and leaves the order untouched.
        form(tech1, id, "complete", "completionNotes", "  ", 2)
                .andExpect(redirectedUrl("/work-orders/" + id))
                .andExpect(flash().attribute("failure", containsString("is required")));
        assertThat(orders.findById(id).orElseThrow().getStatus()).isEqualTo(WorkOrderStatus.IN_PROGRESS);

        form(tech1, id, "complete", "completionNotes", "Replaced flange gasket", 2)
                .andExpect(flash().attributeExists("success"));
        form(supervisor, id, "verify", null, null, 3).andExpect(flash().attributeExists("success"));

        mvc.perform(get("/work-orders/{id}", id).with(user(supervisor)))
                .andExpect(content().string(containsString("Replaced flange gasket")))
                .andExpect(content().string(containsString("Verified")));
        assertThat(orders.findById(id).orElseThrow().getStatus()).isEqualTo(WorkOrderStatus.VERIFIED);
    }

    @Test
    void invalidTransitionFromTheBrowserShowsAConflictPage() throws Exception {
        long id = createAssignedTo(tech1);

        form(tech1, id, "complete", "completionNotes", "skip ahead", 1)
                .andExpect(status().isConflict())
                .andExpect(content().string(containsString("Cannot complete a work order that is assigned")));
    }

    @Test
    void technicianCannotOpenAnotherTechniciansOrder() throws Exception {
        long id = createAssignedTo(tech1);

        mvc.perform(get("/work-orders/{id}", id).with(user(tech2))).andExpect(status().isNotFound());
        form(tech2, id, "start", null, null, 1).andExpect(status().isNotFound());
        mvc.perform(get("/my-work").with(user(tech2)))
                .andExpect(content().string(not(containsString("/work-orders/" + id + "\""))));
    }

    @Test
    void techniciansCannotReachManagerPagesOrActions() throws Exception {
        long id = createAssignedTo(tech1);

        mvc.perform(get("/work-orders/new").with(user(tech1))).andExpect(status().isForbidden());
        mvc.perform(get("/work-orders/{id}/cancel", id).with(user(tech1))).andExpect(status().isForbidden());
        form(tech1, id, "assign", "assigneeId", String.valueOf(tech1.getId()), 1)
                .andExpect(status().isForbidden());
        form(supervisor, id, "start", null, null, 1).andExpect(status().isForbidden());
    }

    @Test
    void managersAreRedirectedFromMyWorkToActiveOrders() throws Exception {
        mvc.perform(get("/my-work").with(user(supervisor)))
                .andExpect(redirectedUrl("/work-orders?active=true"));
    }

    @Test
    void cancelFlowAsksForAReason() throws Exception {
        long id = createAssignedTo(tech1);

        mvc.perform(get("/work-orders/{id}/cancel", id).with(user(supervisor)))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("name=\"reason\"")));
        form(supervisor, id, "cancel", "reason", "", 1)
                .andExpect(flash().attribute("failure", containsString("is required")));
        form(supervisor, id, "cancel", "reason", "Duplicate of an earlier request", 1)
                .andExpect(flash().attributeExists("success"));

        WorkOrder stored = orders.findById(id).orElseThrow();
        assertThat(stored.getStatus()).isEqualTo(WorkOrderStatus.CANCELLED);
        assertThat(stored.getStatusReason()).isEqualTo("Duplicate of an earlier request");
    }

    @Test
    void listFiltersAreLenientInTheBrowser() throws Exception {
        mvc.perform(get("/work-orders").param("status", "BOGUS").param("assetId", "abc")
                        .param("overdue", "maybe").with(user(supervisor)))
                .andExpect(status().isOk());
    }

    // ---- helpers ------------------------------------------------------------------------------

    private long createAssignedTo(AppUserPrincipal tech) throws Exception {
        String location = mvc.perform(post("/work-orders").with(user(supervisor)).with(csrf())
                        .param("assetId", asset.getId().toString()).param("type", "CORRECTIVE")
                        .param("priority", "MEDIUM").param("description", "Check bearing temperature")
                        .param("dueDate", DUE).param("assigneeId", String.valueOf(tech.getId())))
                .andExpect(status().is3xxRedirection())
                .andReturn().getResponse().getRedirectedUrl();
        return Long.parseLong(location.substring(location.lastIndexOf('/') + 1));
    }

    private org.springframework.test.web.servlet.ResultActions form(AppUserPrincipal who, long id, String action,
            String field, String value, long version) throws Exception {
        var request = post("/work-orders/{id}/{action}", id, action).with(user(who)).with(csrf())
                .param("version", String.valueOf(version));
        if (field != null) {
            request.param(field, value);
        }
        return mvc.perform(request);
    }
}
