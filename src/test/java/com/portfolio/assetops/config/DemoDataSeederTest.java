package com.portfolio.assetops.config;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.portfolio.assetops.user.User;
import com.portfolio.assetops.user.UserRepository;
import java.time.ZoneId;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.crypto.password.PasswordEncoder;

@ExtendWith(MockitoExtension.class)
class DemoDataSeederTest {

    @Mock
    UserRepository users;
    @Mock
    PasswordEncoder passwordEncoder;

    private DemoDataSeeder seeder(String password) {
        return new DemoDataSeeder(users, passwordEncoder,
                new AssetOpsProperties(ZoneId.of("Asia/Kuching"), new AssetOpsProperties.Demo(password),
                AssetOpsProperties.Maintenance.defaults()));
    }

    @Test
    void refusesToSeedWithoutAStrongEnoughPassword() {
        assertThatThrownBy(() -> seeder(null).run(null)).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> seeder("short").run(null)).isInstanceOf(IllegalStateException.class);
        verify(users, never()).save(any());
    }

    @Test
    void createsEveryMissingAccount() {
        when(users.existsByEmail(anyString())).thenReturn(false);
        when(passwordEncoder.encode(anyString())).thenReturn("$2a$hash");

        seeder("long-enough-password").run(null);

        verify(users, times(DemoDataSeeder.ACCOUNTS.size())).save(any(User.class));
    }

    @Test
    void isIdempotentWhenAccountsAlreadyExist() {
        when(users.existsByEmail(anyString())).thenReturn(true);

        seeder("long-enough-password").run(null);

        verify(users, never()).save(any());
    }
}
