package com.portfolio.assetops.user;

import org.springframework.boot.test.context.TestComponent;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.transaction.annotation.Transactional;

/**
 * Test fixture that persists users directly (bypassing admin-only service methods).
 * Lives in the {@code user} package to use package-private mutators.
 */
@TestComponent
public class TestUsers {

    private final UserRepository users;
    private final PasswordEncoder passwordEncoder;

    public TestUsers(UserRepository users, PasswordEncoder passwordEncoder) {
        this.users = users;
        this.passwordEncoder = passwordEncoder;
    }

    @Transactional
    public User create(String email, Role role, String password, boolean enabled) {
        User user = new User(email, passwordEncoder.encode(password), "IT " + role.label(), role);
        if (!enabled) {
            user.updateProfile(user.getDisplayName(), role, false);
        }
        return users.saveAndFlush(user);
    }
}
