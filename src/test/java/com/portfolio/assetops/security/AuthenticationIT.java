package com.portfolio.assetops.security;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestBuilders.formLogin;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.security.test.web.servlet.response.SecurityMockMvcResultMatchers.authenticated;
import static org.springframework.security.test.web.servlet.response.SecurityMockMvcResultMatchers.unauthenticated;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrlPattern;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.portfolio.assetops.IntegrationTestSupport;
import com.portfolio.assetops.user.Role;
import com.portfolio.assetops.user.User;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;

class AuthenticationIT extends IntegrationTestSupport {

    @ParameterizedTest
    @EnumSource(Role.class)
    void everyRoleCanSignInAndLandsOnDashboard(Role role) throws Exception {
        User account = newUser(role);

        mvc.perform(formLogin("/login").user(account.getEmail()).password(PASSWORD))
                .andExpect(authenticated().withRoles(role.name()))
                .andExpect(redirectedUrl("/"));
    }

    @Test
    void emailIsCaseInsensitiveAtLogin() throws Exception {
        User account = newUser(Role.SUPERVISOR);

        mvc.perform(formLogin("/login").user(account.getEmail().toUpperCase()).password(PASSWORD))
                .andExpect(authenticated());
    }

    @Test
    void wrongPasswordIsRejected() throws Exception {
        User account = newUser(Role.ADMIN);

        mvc.perform(formLogin("/login").user(account.getEmail()).password("wrong-password-123"))
                .andExpect(unauthenticated())
                .andExpect(redirectedUrl("/login?error"));
    }

    @Test
    void disabledAccountCannotSignInEvenWithCorrectPassword() throws Exception {
        User account = newDisabledUser(Role.TECHNICIAN);

        mvc.perform(formLogin("/login").user(account.getEmail()).password(PASSWORD))
                .andExpect(unauthenticated())
                .andExpect(redirectedUrl("/login?error"));
    }

    @Test
    void loginWithoutCsrfTokenIsRejected() throws Exception {
        User account = newUser(Role.ADMIN);

        mvc.perform(post("/login").param("username", account.getEmail()).param("password", PASSWORD))
                .andExpect(status().isForbidden())
                .andExpect(unauthenticated());
    }

    @Test
    void anonymousPageRequestRedirectsToLogin() throws Exception {
        mvc.perform(get("/"))
                .andExpect(status().isFound())
                .andExpect(redirectedUrlPattern("**/login"));
    }

    @Test
    void anonymousApiRequestGets401ProblemJsonNotRedirect() throws Exception {
        mvc.perform(get("/api/v1/me").accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(401))
                .andExpect(jsonPath("$.instance").value("/api/v1/me"));
    }

    @Test
    void authenticatedApiRequestReturnsCallerIdentityWithoutSecrets() throws Exception {
        User account = newUser(Role.SUPERVISOR);

        mvc.perform(get("/api/v1/me").with(user(principal(account))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(account.getId()))
                .andExpect(jsonPath("$.email").value(account.getEmail()))
                .andExpect(jsonPath("$.role").value("SUPERVISOR"))
                .andExpect(jsonPath("$.password").doesNotExist())
                .andExpect(jsonPath("$.passwordHash").doesNotExist());
    }

    @Test
    void navigationIsRoleSpecific() throws Exception {
        mvc.perform(get("/").with(user(principal(newUser(Role.ADMIN)))))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("href=\"/admin/users\"")));

        mvc.perform(get("/").with(user(principal(newUser(Role.TECHNICIAN)))))
                .andExpect(status().isOk())
                .andExpect(content().string(not(containsString("href=\"/admin/users\""))));
    }

    @Test
    void logoutRequiresPostWithCsrfAndEndsSession() throws Exception {
        User account = newUser(Role.TECHNICIAN);

        mvc.perform(post("/logout").with(user(principal(account))))
                .andExpect(status().isForbidden());

        mvc.perform(post("/logout").with(user(principal(account))).with(csrf()))
                .andExpect(redirectedUrl("/login?logout"))
                .andExpect(unauthenticated());
    }

    @Test
    void publicResourcesAndSecurityHeaders() throws Exception {
        mvc.perform(get("/login"))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Security-Policy", containsString("default-src 'self'")))
                .andExpect(header().string("X-Content-Type-Options", "nosniff"))
                .andExpect(header().string("X-Frame-Options", "DENY"));

        mvc.perform(get("/css/app.css")).andExpect(status().isOk());
    }

    @Test
    void healthEndpointIsPublicButHidesDetailsFromAnonymousUsers() throws Exception {
        mvc.perform(get("/actuator/health"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"))
                .andExpect(jsonPath("$.components").doesNotExist());

        // Sensitive actuator endpoints are not exposed at all, even to administrators.
        mvc.perform(get("/actuator/env").with(user(principal(newUser(Role.ADMIN)))))
                .andExpect(status().isNotFound());
    }
}
