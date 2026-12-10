package com.portfolio.assetops.maintenance;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.portfolio.assetops.workorder.Priority;
import java.time.LocalDate;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class MaintenancePlanTest {

    private static MaintenancePlan plan(int interval, LocalDate next, String instructions) {
        return new MaintenancePlan(null, "  Lubricate bearings ", instructions, interval, next, Priority.LOW, null);
    }

    @Test
    void advanceMovesByOneIntervalIncludingAcrossMonthAndLeapDay() {
        MaintenancePlan p = plan(30, LocalDate.of(2028, 2, 1), null);
        p.advance();
        assertThat(p.getNextDueDate()).isEqualTo(LocalDate.of(2028, 3, 2)); // 2028 is a leap year
        p.advance();
        assertThat(p.getNextDueDate()).isEqualTo(LocalDate.of(2028, 4, 1));
    }

    @ParameterizedTest
    @ValueSource(ints = {0, -1, 3651})
    void intervalsOutsideOneToTenYearsAreRejected(int interval) {
        assertThatThrownBy(() -> plan(interval, LocalDate.of(2027, 1, 1), null))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void workOrderDescriptionCombinesTitleAndInstructionsWithinTheColumnLimit() {
        assertThat(plan(7, LocalDate.of(2027, 1, 1), "  ").workOrderDescription()).isEqualTo("Lubricate bearings");
        assertThat(plan(7, LocalDate.of(2027, 1, 1), "Use grade 2 grease").workOrderDescription())
                .isEqualTo("Lubricate bearings\n\nUse grade 2 grease");
        assertThat(plan(7, LocalDate.of(2027, 1, 1), "x".repeat(2000)).workOrderDescription()).hasSize(2000);
    }
}
