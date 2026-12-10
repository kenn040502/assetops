package com.portfolio.assetops.config;

import com.portfolio.assetops.user.Role;
import com.portfolio.assetops.user.User;
import com.portfolio.assetops.user.UserRepository;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.core.annotation.Order;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Seeds fictional demo accounts. Active only with the {@code demo} profile, so production-like
 * runs never contain known accounts. The password comes from {@code DEMO_USER_PASSWORD}
 * (never committed) and seeding is idempotent: existing emails are left untouched.
 */
@Component
@Profile("demo")
@Order(1)
public class DemoDataSeeder implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(DemoDataSeeder.class);
    private static final int MIN_PASSWORD_LENGTH = 12;

    record DemoAccount(String email, String displayName, Role role) {
    }

    static final List<DemoAccount> ACCOUNTS = List.of(
            new DemoAccount("admin@assetops.test", "Aisha Admin", Role.ADMIN),
            new DemoAccount("supervisor@assetops.test", "Sam Supervisor", Role.SUPERVISOR),
            new DemoAccount("tech1@assetops.test", "Tariq Technician", Role.TECHNICIAN),
            new DemoAccount("tech2@assetops.test", "Mei Technician", Role.TECHNICIAN));

    private final UserRepository users;
    private final PasswordEncoder passwordEncoder;
    private final AssetOpsProperties properties;

    public DemoDataSeeder(UserRepository users, PasswordEncoder passwordEncoder, AssetOpsProperties properties) {
        this.users = users;
        this.passwordEncoder = passwordEncoder;
        this.properties = properties;
    }

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        String password = properties.demo().password();
        if (password == null || password.length() < MIN_PASSWORD_LENGTH) {
            throw new IllegalStateException("The demo profile requires DEMO_USER_PASSWORD (at least "
                    + MIN_PASSWORD_LENGTH + " characters). See .env.example.");
        }
        int created = 0;
        for (DemoAccount account : ACCOUNTS) {
            if (!users.existsByEmail(account.email())) {
                users.save(new User(account.email(), passwordEncoder.encode(password), account.displayName(),
                        account.role()));
                created++;
            }
        }
        log.info("Demo seed: {} account(s) created, {} already present", created, ACCOUNTS.size() - created);
    }
}
