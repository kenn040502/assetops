package com.portfolio.assetops.maintenance;

import com.portfolio.assetops.asset.Site;
import com.portfolio.assetops.workorder.Priority;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import org.springframework.format.annotation.DateTimeFormat;

/** Request/response shapes for maintenance plans. */
public final class MaintenanceDtos {

    private MaintenanceDtos() {
    }

    /** {@code dueSoon}: the next occurrence is inside the generation horizon (it will be, or can be, generated). */
    public record PlanView(Long id, Long assetId, String assetCode, String assetName, boolean assetRetired,
                           Long siteId, String siteCode, String title, String instructions, int intervalDays,
                           LocalDate nextDueDate, Priority priority, boolean active, boolean dueSoon,
                           long version, Instant createdAt, Instant updatedAt) {

        static PlanView from(MaintenancePlan p, LocalDate horizonEnd) {
            var asset = p.getAsset();
            Site site = asset.getSite();
            return new PlanView(p.getId(), asset.getId(), asset.getAssetCode(), asset.getName(), asset.isRetired(),
                    site.getId(), site.getCode(), p.getTitle(), p.getInstructions(), p.getIntervalDays(),
                    p.getNextDueDate(), p.getPriority(), p.isActive(),
                    p.isActive() && !p.getNextDueDate().isAfter(horizonEnd),
                    p.getVersion(), p.getCreatedAt(), p.getUpdatedAt());
        }
    }

    public record PlanFilter(Long assetId, Long siteId, Boolean active,
                             @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate dueBefore) {

        public static PlanFilter forAsset(long assetId) {
            return new PlanFilter(assetId, null, null, null);
        }
    }

    /** Create request (API body and web form). */
    public static class PlanForm {

        @NotNull
        private Long assetId;

        @NotBlank
        @Size(max = 200)
        private String title;

        @Size(max = 2000)
        private String instructions;

        @NotNull
        @Min(1)
        @Max(MaintenancePlan.MAX_INTERVAL_DAYS)
        private Integer intervalDays;

        @NotNull
        @DateTimeFormat(iso = DateTimeFormat.ISO.DATE)
        private LocalDate nextDueDate;

        @NotNull
        private Priority priority = Priority.MEDIUM;

        /** Only used by the web edit form; ignored on create. */
        private boolean active = true;

        /** Only used by the web edit form. */
        private Long version;

        public static PlanForm from(PlanView plan) {
            PlanForm form = new PlanForm();
            form.assetId = plan.assetId();
            form.title = plan.title();
            form.instructions = plan.instructions();
            form.intervalDays = plan.intervalDays();
            form.nextDueDate = plan.nextDueDate();
            form.priority = plan.priority();
            form.active = plan.active();
            form.version = plan.version();
            return form;
        }

        public PlanPatch toPatch() {
            return new PlanPatch(title, instructions == null ? "" : instructions, intervalDays, nextDueDate,
                    priority, active, version);
        }

        public Long getAssetId() {
            return assetId;
        }

        public void setAssetId(Long assetId) {
            this.assetId = assetId;
        }

        public String getTitle() {
            return title;
        }

        public void setTitle(String title) {
            this.title = title;
        }

        public String getInstructions() {
            return instructions;
        }

        public void setInstructions(String instructions) {
            this.instructions = instructions;
        }

        public Integer getIntervalDays() {
            return intervalDays;
        }

        public void setIntervalDays(Integer intervalDays) {
            this.intervalDays = intervalDays;
        }

        public LocalDate getNextDueDate() {
            return nextDueDate;
        }

        public void setNextDueDate(LocalDate nextDueDate) {
            this.nextDueDate = nextDueDate;
        }

        public Priority getPriority() {
            return priority;
        }

        public void setPriority(Priority priority) {
            this.priority = priority;
        }

        public boolean isActive() {
            return active;
        }

        public void setActive(boolean active) {
            this.active = active;
        }

        public Long getVersion() {
            return version;
        }

        public void setVersion(Long version) {
            this.version = version;
        }
    }

    /**
     * Partial update: null means "unchanged". An empty {@code instructions} string clears them.
     * The asset cannot be changed; create a new plan instead.
     */
    public record PlanPatch(@Size(max = 200) String title, @Size(max = 2000) String instructions,
                            @Min(1) @Max(MaintenancePlan.MAX_INTERVAL_DAYS) Integer intervalDays,
                            LocalDate nextDueDate, Priority priority, Boolean active, @NotNull Long version) {
    }

    /** One generated (or already existing, hence skipped) occurrence. */
    public record Occurrence(LocalDate scheduledFor, Long workOrderId, boolean created) {
    }

    /**
     * Outcome of a generation run for one plan.
     *
     * @param occurrences  occurrences handled, oldest first; {@code created=false} means the order already
     *                     existed (e.g. the plan was moved back to a date that had been generated)
     * @param limitReached the catch-up limit stopped the run while occurrences were still due; the next run
     *                     continues from {@code nextDueDate}
     */
    public record GenerationResult(Long planId, List<Occurrence> occurrences, LocalDate nextDueDate,
                                   boolean limitReached) {

        public long createdCount() {
            return occurrences.stream().filter(Occurrence::created).count();
        }
    }
}
