package com.portfolio.assetops.common;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;

class PageRequestsTest {

    private static final Set<String> ALLOWED = Set.of("name", "updatedAt");
    private static final Sort DEFAULT = Sort.by("name");

    @Test
    void defaultsToFirstPageOfTwentyWithDefaultSort() {
        Pageable p = PageRequests.of(null, null, null, ALLOWED, DEFAULT);
        assertThat(p.getPageNumber()).isZero();
        assertThat(p.getPageSize()).isEqualTo(20);
        assertThat(p.getSort()).isEqualTo(DEFAULT);
    }

    @Test
    void acceptsTheMaximumSizeAndRejectsAnythingOutsideOneToHundred() {
        assertThat(PageRequests.of(0, 100, null, ALLOWED, DEFAULT).getPageSize()).isEqualTo(100);
        assertThatThrownBy(() -> PageRequests.of(0, 101, null, ALLOWED, DEFAULT))
                .isInstanceOf(BusinessRuleException.class).extracting("field").isEqualTo("size");
        assertThatThrownBy(() -> PageRequests.of(0, 0, null, ALLOWED, DEFAULT))
                .isInstanceOf(BusinessRuleException.class);
        assertThatThrownBy(() -> PageRequests.of(-1, 10, null, ALLOWED, DEFAULT))
                .isInstanceOf(BusinessRuleException.class).extracting("field").isEqualTo("page");
    }

    @Test
    void parsesDirectionAndAddsIdTieBreaker() {
        Sort sort = PageRequests.of(0, 10, "updatedAt,DESC", ALLOWED, DEFAULT).getSort();
        assertThat(sort.getOrderFor("updatedAt").getDirection()).isEqualTo(Sort.Direction.DESC);
        assertThat(sort.getOrderFor("id")).isNotNull();
    }

    @Test
    void rejectsFieldsOutsideTheAllowlistAndBadDirections() {
        assertThatThrownBy(() -> PageRequests.of(0, 10, "passwordHash", ALLOWED, DEFAULT))
                .isInstanceOf(BusinessRuleException.class).extracting("field").isEqualTo("sort");
        assertThatThrownBy(() -> PageRequests.of(0, 10, "name,sideways", ALLOWED, DEFAULT))
                .isInstanceOf(BusinessRuleException.class);
        assertThatThrownBy(() -> PageRequests.of(0, 10, "name,asc,extra", ALLOWED, DEFAULT))
                .isInstanceOf(BusinessRuleException.class);
    }
}
