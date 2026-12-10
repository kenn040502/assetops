package com.portfolio.assetops.config;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestBuilders.formLogin;
import static org.springframework.security.test.web.servlet.response.SecurityMockMvcResultMatchers.authenticated;

import com.portfolio.assetops.IntegrationTestSupport;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;

/** Phase 1 gate: the three roles can sign in with the locally seeded demo accounts. */
@ActiveProfiles("demo")
@TestPropertySource(properties = "assetops.demo.password=" + DemoProfileIT.DEMO_PASSWORD)
class DemoProfileIT extends IntegrationTestSupport {

    static final String DEMO_PASSWORD = "demo-profile-test-password";

    @Test
    void seededAdminSupervisorAndTechnicianCanSignIn() throws Exception {
        mvc.perform(formLogin("/login").user("admin@assetops.test").password(DEMO_PASSWORD))
                .andExpect(authenticated().withRoles("ADMIN"));
        mvc.perform(formLogin("/login").user("supervisor@assetops.test").password(DEMO_PASSWORD))
                .andExpect(authenticated().withRoles("SUPERVISOR"));
        mvc.perform(formLogin("/login").user("tech1@assetops.test").password(DEMO_PASSWORD))
                .andExpect(authenticated().withRoles("TECHNICIAN"));
    }
}
