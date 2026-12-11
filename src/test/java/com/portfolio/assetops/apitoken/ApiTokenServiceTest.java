package com.portfolio.assetops.apitoken;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

import com.portfolio.assetops.audit.AuditService;
import com.portfolio.assetops.common.BusinessCalendar;
import com.portfolio.assetops.user.UserRepository;
import java.util.EnumSet;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class ApiTokenServiceTest {

    private final ApiTokenRepository repository = mock(ApiTokenRepository.class);
    private final ApiTokenService service = new ApiTokenService(repository, mock(UserRepository.class),
            mock(AuditService.class), mock(BusinessCalendar.class));

    @ParameterizedTest
    @ValueSource(strings = {"", "aop_", "aop_tooShort", "xyz_AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA",
            "aop_AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA+", "aop_AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA"})
    void malformedTokensAreRejectedWithoutADatabaseLookup(String presented) {
        assertThat(service.authenticate(presented)).isEmpty();
        verifyNoInteractions(repository);
    }

    @Test
    void nullIsRejected() {
        assertThat(service.authenticate(null)).isEmpty();
        verifyNoInteractions(repository);
    }

    @Test
    void digestIsHexSha256() {
        // SHA-256("abc"), FIPS 180-2 test vector.
        assertThat(ApiTokenService.digest("abc"))
                .isEqualTo("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad");
    }

    @Test
    void scopesRoundTripInAStableOrder() {
        String stored = ApiScope.join(EnumSet.of(ApiScope.ASSETS_WRITE, ApiScope.REPORTS_READ));
        assertThat(stored).isEqualTo("reports:read assets:write");
        assertThat(ApiScope.parse(stored)).containsExactlyInAnyOrder(ApiScope.REPORTS_READ, ApiScope.ASSETS_WRITE);
        assertThat(ApiScope.REPORTS_READ.authority()).isEqualTo("SCOPE_reports:read");
        assertThatThrownBy(() -> ApiScope.parse("admin:all")).isInstanceOf(IllegalArgumentException.class);
    }
}
