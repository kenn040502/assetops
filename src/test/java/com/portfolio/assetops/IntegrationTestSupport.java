package com.portfolio.assetops;

import com.portfolio.assetops.security.AppUserPrincipal;
import com.portfolio.assetops.user.Role;
import com.portfolio.assetops.user.TestUsers;
import com.portfolio.assetops.user.User;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.web.servlet.MockMvc;

/**
 * Base class for integration tests: full application context, MockMvc with the real
 * security filter chain, and a MySQL Testcontainer shared through Spring's context cache.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import({TestcontainersConfiguration.class, TestUsers.class})
public abstract class IntegrationTestSupport {

    protected static final String PASSWORD = "integration-test-pass";

    @Autowired
    protected MockMvc mvc;

    @Autowired
    protected TestUsers testUsers;

    /** Creates a uniquely named user so tests never depend on each other's data. */
    protected User newUser(Role role) {
        return testUsers.create(uniqueEmail(role), role, PASSWORD, true);
    }

    protected User newDisabledUser(Role role) {
        return testUsers.create(uniqueEmail(role), role, PASSWORD, false);
    }

    protected static AppUserPrincipal principal(User user) {
        return AppUserPrincipal.from(user);
    }

    protected static String uniqueEmail(Role role) {
        return role.name().toLowerCase() + "-" + UUID.randomUUID().toString().substring(0, 8) + "@it.assetops.test";
    }
}
