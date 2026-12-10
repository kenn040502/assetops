package com.portfolio.assetops.audit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.portfolio.assetops.common.BusinessCalendar;
import com.portfolio.assetops.user.UserRepository;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.api.Test;

class AuditServiceTest {

    private final AuditService service = new AuditService(mock(AuditEventRepository.class),
            mock(UserRepository.class), mock(BusinessCalendar.class), new ObjectMapper());

    @ParameterizedTest
    @ValueSource(strings = {"password", "newPassword", "passwordHash", "apiToken", "clientSecret", "credentials"})
    void credentialLikeKeysAreRefused(String key) {
        assertThatThrownBy(() -> service.serialize(Map.of(key, "x")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining(key);
    }

    @Test
    void detailsAreCompactJsonInInsertionOrder() {
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("changed", List.of("role", "enabled"));
        details.put("enabled", false);
        assertThat(service.serialize(details)).isEqualTo("{\"changed\":[\"role\",\"enabled\"],\"enabled\":false}");
        assertThat(service.serialize(Map.of())).isNull();
    }

    @Test
    void longDetailsAreTruncatedToTheColumnSize() {
        String text = service.serialize(Map.of("note", "x".repeat(5000)));
        assertThat(text).hasSize(AuditService.MAX_DETAILS).endsWith("…");
    }

    @Test
    void labelsAreReadable() {
        assertThat(AuditAction.WORK_ORDER_VERIFIED.label()).isEqualTo("Work order verified");
        assertThat(AuditAction.CORRECTIVE_ORDER_RAISED.entityType()).isEqualTo(AuditAction.EntityType.INSPECTION);
    }
}
