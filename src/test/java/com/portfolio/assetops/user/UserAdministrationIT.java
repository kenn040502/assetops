package com.portfolio.assetops.user;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestBuilders.formLogin;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.portfolio.assetops.IntegrationTestSupport;
import com.portfolio.assetops.user.UserDtos.CreateUserForm;
import jakarta.servlet.RequestDispatcher;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.test.context.support.WithMockUser;

class UserAdministrationIT extends IntegrationTestSupport {

    @Autowired
    UserRepository users;

    @Autowired
    UserService userService;

    @Test
    void onlyAdministratorsCanOpenUserManagement() throws Exception {
        mvc.perform(get("/admin/users").with(user(principal(newUser(Role.TECHNICIAN)))))
                .andExpect(status().isForbidden());
        mvc.perform(get("/admin/users").with(user(principal(newUser(Role.SUPERVISOR)))))
                .andExpect(status().isForbidden());
        mvc.perform(get("/admin/users").with(user(principal(newUser(Role.ADMIN)))))
                .andExpect(status().isOk());
    }

    @Test
    void forbiddenBrowserPageIsNotAnApiProblemResponse() throws Exception {
        // The container forwards this 403 to /error (see next test); MockMvc does not perform that dispatch.
        mvc.perform(get("/admin/users").with(user(principal(newUser(Role.TECHNICIAN)))))
                .andExpect(status().isForbidden())
                .andExpect(content().string(""));
    }

    @Test
    void errorPageRendersSafeHtmlWithoutInternals() throws Exception {
        mvc.perform(get("/error").with(user(principal(newUser(Role.TECHNICIAN))))
                        .requestAttr(RequestDispatcher.ERROR_STATUS_CODE, 403)
                        .requestAttr(RequestDispatcher.ERROR_REQUEST_URI, "/admin/users")
                        .requestAttr(RequestDispatcher.ERROR_EXCEPTION, new IllegalStateException("secret internals"))
                        .accept(MediaType.TEXT_HTML))
                .andExpect(status().isForbidden())
                .andExpect(content().string(containsString("have access to this page")))
                .andExpect(content().string(not(containsString("secret internals"))))
                .andExpect(content().string(not(containsString("IllegalStateException"))));
    }

    @Test
    void adminCreatesUserWithHashedPassword() throws Exception {
        String email = uniqueEmail(Role.TECHNICIAN);

        mvc.perform(post("/admin/users").with(user(principal(newUser(Role.ADMIN)))).with(csrf())
                        .param("email", email).param("displayName", "New Tech")
                        .param("role", "TECHNICIAN").param("password", "a-strong-password"))
                .andExpect(redirectedUrl("/admin/users"));

        User created = users.findByEmail(email).orElseThrow();
        assertThat(created.getRole()).isEqualTo(Role.TECHNICIAN);
        assertThat(created.getPasswordHash()).startsWith("$2").doesNotContain("a-strong-password");
    }

    @Test
    void mutationWithoutCsrfTokenIsRejectedAndNothingPersists() throws Exception {
        String email = uniqueEmail(Role.TECHNICIAN);

        mvc.perform(post("/admin/users").with(user(principal(newUser(Role.ADMIN))))
                        .param("email", email).param("displayName", "No Csrf")
                        .param("role", "TECHNICIAN").param("password", "a-strong-password"))
                .andExpect(status().isForbidden());

        assertThat(users.existsByEmail(email)).isFalse();
    }

    @Test
    void duplicateEmailIsRejectedCaseInsensitivelyWithoutSecondRow() throws Exception {
        User existing = newUser(Role.TECHNICIAN);

        mvc.perform(post("/admin/users").with(user(principal(newUser(Role.ADMIN)))).with(csrf())
                        .param("email", existing.getEmail().toUpperCase()).param("displayName", "Dup")
                        .param("role", "TECHNICIAN").param("password", "a-strong-password"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("already exists")));

        assertThat(users.findAll()).filteredOn(u -> u.getEmail().equals(existing.getEmail())).hasSize(1);
    }

    @Test
    void invalidFormShowsFieldErrors() throws Exception {
        mvc.perform(post("/admin/users").with(user(principal(newUser(Role.ADMIN)))).with(csrf())
                        .param("email", "not-an-email").param("displayName", "")
                        .param("role", "TECHNICIAN").param("password", "short"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Please correct the highlighted fields")))
                .andExpect(content().string(containsString("between 12 and 72 characters")));
    }

    @Test
    @WithMockUser(roles = "SUPERVISOR")
    void serviceLayerDeniesNonAdminsRegardlessOfController() {
        CreateUserForm form = new CreateUserForm();
        form.setEmail(uniqueEmail(Role.TECHNICIAN));
        form.setDisplayName("Bypass");
        form.setRole(Role.ADMIN);
        form.setPassword("a-strong-password");

        assertThatThrownBy(() -> userService.create(form)).isInstanceOf(AccessDeniedException.class);
        assertThat(users.existsByEmail(form.getEmail())).isFalse();
    }

    @Test
    void disablingAUserExpiresTheirActiveSession() throws Exception {
        User technician = newUser(Role.TECHNICIAN);
        MockHttpSession session = (MockHttpSession) mvc
                .perform(formLogin("/login").user(technician.getEmail()).password(PASSWORD))
                .andReturn().getRequest().getSession(false);
        assertThat(session).isNotNull();
        mvc.perform(get("/").session(session)).andExpect(status().isOk());

        mvc.perform(post("/admin/users/{id}", technician.getId())
                        .with(user(principal(newUser(Role.ADMIN)))).with(csrf())
                        .param("displayName", technician.getDisplayName()).param("role", "TECHNICIAN")
                        .param("version", String.valueOf(technician.getVersion())))
                // "enabled" checkbox omitted => false
                .andExpect(redirectedUrl("/admin/users"));

        mvc.perform(get("/").session(session)).andExpect(redirectedUrl("/login?expired"));
        assertThat(users.findById(technician.getId()).orElseThrow().isEnabled()).isFalse();
    }

    @Test
    void adminCannotRemoveTheirOwnAdminAccess() throws Exception {
        User admin = newUser(Role.ADMIN);

        mvc.perform(post("/admin/users/{id}", admin.getId()).with(user(principal(admin))).with(csrf())
                        .param("displayName", admin.getDisplayName()).param("role", "TECHNICIAN")
                        .param("enabled", "true").param("version", String.valueOf(admin.getVersion())))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("cannot remove your own administrator access")));

        assertThat(users.findById(admin.getId()).orElseThrow().getRole()).isEqualTo(Role.ADMIN);
    }

    @Test
    void staleEditIsRejectedWithConflict() throws Exception {
        User target = newUser(Role.TECHNICIAN);
        User admin = newUser(Role.ADMIN);

        mvc.perform(post("/admin/users/{id}", target.getId()).with(user(principal(admin))).with(csrf())
                        .param("displayName", "First edit").param("role", "TECHNICIAN").param("enabled", "true")
                        .param("version", String.valueOf(target.getVersion())))
                .andExpect(redirectedUrl("/admin/users"));

        mvc.perform(post("/admin/users/{id}", target.getId()).with(user(principal(admin))).with(csrf())
                        .param("displayName", "Stale edit").param("role", "TECHNICIAN").param("enabled", "true")
                        .param("version", String.valueOf(target.getVersion())))
                .andExpect(status().isConflict());

        assertThat(users.findById(target.getId()).orElseThrow().getDisplayName()).isEqualTo("First edit");
    }
}
