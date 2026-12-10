package com.portfolio.assetops.workorder;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.portfolio.assetops.asset.Asset;
import com.portfolio.assetops.asset.AssetCategory;
import com.portfolio.assetops.asset.Criticality;
import com.portfolio.assetops.asset.Site;
import com.portfolio.assetops.common.BusinessCalendar;
import com.portfolio.assetops.common.ConflictException;
import com.portfolio.assetops.config.AssetOpsProperties;
import com.portfolio.assetops.user.Role;
import com.portfolio.assetops.user.User;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.EnumSet;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.test.util.ReflectionTestUtils;

/** The state machine in isolation: every (status, action) pair is either allowed or a 409. */
class WorkOrderLifecycleTest {

    private static final Instant NOW = Instant.parse("2026-12-10T08:00:00Z");
    private static final User TECH = user(7L, Role.TECHNICIAN);
    private static final User SUPERVISOR = user(2L, Role.SUPERVISOR);

    /** Action name → the transition it performs. */
    private static final Map<String, Consumer<WorkOrder>> ACTIONS = Map.of(
            "assign", wo -> wo.assign(TECH),
            "start", wo -> wo.start(NOW),
            "complete", wo -> wo.complete("done", NOW),
            "verify", wo -> wo.verify(SUPERVISOR, NOW),
            "reopen", wo -> wo.reopen("not done"),
            "cancel", wo -> wo.cancel("not needed"));

    /** The specification's allowed transitions; everything else must be rejected. */
    private static final Map<String, Set<WorkOrderStatus>> ALLOWED_FROM = Map.of(
            "assign", EnumSet.of(WorkOrderStatus.OPEN, WorkOrderStatus.ASSIGNED),
            "start", EnumSet.of(WorkOrderStatus.ASSIGNED),
            "complete", EnumSet.of(WorkOrderStatus.IN_PROGRESS),
            "verify", EnumSet.of(WorkOrderStatus.COMPLETED),
            "reopen", EnumSet.of(WorkOrderStatus.COMPLETED),
            "cancel", EnumSet.of(WorkOrderStatus.OPEN, WorkOrderStatus.ASSIGNED));

    @ParameterizedTest
    @EnumSource(WorkOrderStatus.class)
    void everyActionIsAllowedExactlyFromItsSpecifiedStatuses(WorkOrderStatus from) {
        ACTIONS.forEach((name, action) -> {
            WorkOrder wo = orderIn(from);
            if (ALLOWED_FROM.get(name).contains(from)) {
                assertThatCode(() -> action.accept(wo)).as("%s from %s", name, from).doesNotThrowAnyException();
            } else {
                assertThatThrownBy(() -> action.accept(wo)).as("%s from %s", name, from)
                        .isInstanceOf(ConflictException.class);
                assertThat(wo.getStatus()).as("status unchanged after rejected %s", name).isEqualTo(from);
            }
        });
    }

    @Test
    void happyPathRecordsWhoAndWhen() {
        WorkOrder wo = orderIn(WorkOrderStatus.OPEN);
        wo.assign(TECH);
        wo.start(NOW);
        wo.complete("  Replaced bearing  ", NOW);
        wo.verify(SUPERVISOR, NOW.plusSeconds(60));

        assertThat(wo.getStatus()).isEqualTo(WorkOrderStatus.VERIFIED);
        assertThat(wo.getCompletionNotes()).isEqualTo("Replaced bearing");
        assertThat(wo.getVerifiedBy()).isSameAs(SUPERVISOR);
        assertThat(wo.getVerifiedAt()).isEqualTo(NOW.plusSeconds(60));
    }

    @Test
    void reopenReturnsToTheSameTechnicianAndClearsTheCompletion() {
        WorkOrder wo = orderIn(WorkOrderStatus.COMPLETED);

        wo.reopen("Vibration still present");

        assertThat(wo.getStatus()).isEqualTo(WorkOrderStatus.ASSIGNED);
        assertThat(wo.getAssignee()).isSameAs(TECH);
        assertThat(wo.getCompletionNotes()).isNull();
        assertThat(wo.getCompletedAt()).isNull();
        assertThat(wo.getStatusReason()).isEqualTo("Vibration still present");
    }

    @Test
    void overdueFlipsExactlyAtLocalMidnightInKuching() {
        WorkOrder wo = orderIn(WorkOrderStatus.ASSIGNED); // due 2026-12-10

        // 23:59:59 local on the due date (15:59:59 UTC): not yet overdue.
        assertThat(wo.isOverdue(calendarAt("2026-12-10T15:59:59Z").today())).isFalse();
        // 00:00:00 local the next day (16:00:00 UTC, still 10 Dec in UTC): overdue.
        assertThat(wo.isOverdue(calendarAt("2026-12-10T16:00:00Z").today())).isTrue();
    }

    @ParameterizedTest
    @EnumSource(value = WorkOrderStatus.class, names = {"COMPLETED", "VERIFIED", "CANCELLED"})
    void closedWorkIsNeverOverdue(WorkOrderStatus status) {
        assertThat(orderIn(status).isOverdue(LocalDate.of(2030, 1, 1))).isFalse();
    }

    // ---- helpers ----------------------------------------------------------------------------

    static WorkOrder orderIn(WorkOrderStatus status) {
        Asset asset = new Asset(new Site("NBK", "Northbank"), "NBK-P-101", "Pump", AssetCategory.PUMP,
                Criticality.HIGH, null);
        WorkOrder wo = new WorkOrder(asset, WorkOrderType.CORRECTIVE, Priority.HIGH, "Vibration",
                LocalDate.of(2026, 12, 10), SUPERVISOR);
        switch (status) {
            case OPEN -> { }
            case ASSIGNED -> wo.assign(TECH);
            case IN_PROGRESS -> { wo.assign(TECH); wo.start(NOW); }
            case COMPLETED -> { wo.assign(TECH); wo.start(NOW); wo.complete("done", NOW); }
            case VERIFIED -> { wo.assign(TECH); wo.start(NOW); wo.complete("done", NOW); wo.verify(SUPERVISOR, NOW); }
            case CANCELLED -> wo.cancel("not needed");
        }
        return wo;
    }

    static User user(long id, Role role) {
        User user = new User("u" + id + "@assetops.test", "hash", "User " + id, role);
        ReflectionTestUtils.setField(user, "id", id);
        return user;
    }

    private static BusinessCalendar calendarAt(String utc) {
        return new BusinessCalendar(Clock.fixed(Instant.parse(utc), ZoneOffset.UTC),
                new AssetOpsProperties(ZoneId.of("Asia/Kuching"), new AssetOpsProperties.Demo(null),
                AssetOpsProperties.Maintenance.defaults()));
    }
}
