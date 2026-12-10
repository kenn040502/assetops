package com.portfolio.assetops.inspection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.portfolio.assetops.common.ConflictException;
import java.time.Instant;
import org.junit.jupiter.api.Test;

class InspectionTest {

    private static Inspection inspection(InspectionOutcome outcome) {
        return new Inspection(null, null, Instant.parse("2026-12-01T02:00:00Z"), outcome, " observed ");
    }

    @Test
    void aFailureCanBeLinkedToExactlyOneCorrectiveOrder() {
        Inspection failed = inspection(InspectionOutcome.FAIL);
        failed.linkCorrectiveOrder(42);

        assertThat(failed.getCorrectiveOrderId()).isEqualTo(42);
        assertThatThrownBy(() -> failed.linkCorrectiveOrder(43))
                .isInstanceOf(ConflictException.class)
                .hasMessageContaining("already has corrective work order #42");
        assertThat(failed.getCorrectiveOrderId()).isEqualTo(42);
    }

    @Test
    void passAndNotApplicableCannotBeCorrected() {
        assertThatThrownBy(() -> inspection(InspectionOutcome.PASS).linkCorrectiveOrder(1))
                .isInstanceOf(ConflictException.class);
        assertThatThrownBy(() -> inspection(InspectionOutcome.NOT_APPLICABLE).requireCorrectable())
                .isInstanceOf(ConflictException.class);
    }

    @Test
    void notesAreTrimmedAndBlankNotesStoredAsNull() {
        assertThat(inspection(InspectionOutcome.PASS).getNotes()).isEqualTo("observed");
        assertThat(new Inspection(null, null, Instant.EPOCH, InspectionOutcome.PASS, "   ").getNotes()).isNull();
    }
}
