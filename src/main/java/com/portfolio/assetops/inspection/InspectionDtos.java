package com.portfolio.assetops.inspection;

import com.portfolio.assetops.workorder.Priority;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import org.springframework.format.annotation.DateTimeFormat;

/** Request/response shapes for inspections. */
public final class InspectionDtos {

    private InspectionDtos() {
    }

    public record InspectionView(Long id, Long assetId, String assetCode, String assetName, Long siteId,
                                 String siteCode, Long inspectorId, String inspectorName, Instant inspectedAt,
                                 InspectionOutcome outcome, String notes, Long correctiveOrderId,
                                 boolean awaitingCorrection, long version, Instant createdAt) {

        static InspectionView from(Inspection i) {
            var asset = i.getAsset();
            return new InspectionView(i.getId(), asset.getId(), asset.getAssetCode(), asset.getName(),
                    asset.getSite().getId(), asset.getSite().getCode(), i.getInspector().getId(),
                    i.getInspector().getDisplayName(), i.getInspectedAt(), i.getOutcome(), i.getNotes(),
                    i.getCorrectiveOrderId(),
                    i.getOutcome() == InspectionOutcome.FAIL && i.getCorrectiveOrderId() == null,
                    i.getVersion(), i.getCreatedAt());
        }
    }

    /**
     * All optional. {@code from}/{@code to} are inclusive business dates. {@code awaitingCorrection}
     * selects failures with no corrective order yet.
     */
    public record InspectionFilter(Long assetId, Long siteId, InspectionOutcome outcome, Boolean awaitingCorrection,
                                   @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                   @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {

        public static InspectionFilter forAsset(long assetId) {
            return new InspectionFilter(assetId, null, null, null, null, null);
        }
    }

    /**
     * Record request (API body and web form). {@code inspectedAt} is a local date-time in the business
     * timezone, e.g. {@code 2026-12-10T09:30}, as an HTML datetime-local field sends it; it defaults
     * to now and cannot be in the future. Notes are required when the outcome is FAIL.
     */
    public static class RecordInspectionRequest {

        @NotNull
        private Long assetId;

        @NotNull
        private InspectionOutcome outcome;

        @Size(max = 4000)
        private String notes;

        @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME)
        private LocalDateTime inspectedAt;

        public Long getAssetId() {
            return assetId;
        }

        public void setAssetId(Long assetId) {
            this.assetId = assetId;
        }

        public InspectionOutcome getOutcome() {
            return outcome;
        }

        public void setOutcome(InspectionOutcome outcome) {
            this.outcome = outcome;
        }

        public String getNotes() {
            return notes;
        }

        public void setNotes(String notes) {
            this.notes = notes;
        }

        public LocalDateTime getInspectedAt() {
            return inspectedAt;
        }

        public void setInspectedAt(LocalDateTime inspectedAt) {
            this.inspectedAt = inspectedAt;
        }
    }

    /**
     * Corrective work order for a failed inspection. The description defaults to the inspection's
     * notes. {@code version} is the inspection's version.
     */
    public static class CorrectiveOrderRequest {

        @NotNull
        private Priority priority = Priority.HIGH;

        @NotNull
        @DateTimeFormat(iso = DateTimeFormat.ISO.DATE)
        private LocalDate dueDate;

        private Long assigneeId;

        @Size(max = 2000)
        private String description;

        @NotNull
        private Long version;

        public Priority getPriority() {
            return priority;
        }

        public void setPriority(Priority priority) {
            this.priority = priority;
        }

        public LocalDate getDueDate() {
            return dueDate;
        }

        public void setDueDate(LocalDate dueDate) {
            this.dueDate = dueDate;
        }

        public Long getAssigneeId() {
            return assigneeId;
        }

        public void setAssigneeId(Long assigneeId) {
            this.assigneeId = assigneeId;
        }

        public String getDescription() {
            return description;
        }

        public void setDescription(String description) {
            this.description = description;
        }

        public Long getVersion() {
            return version;
        }

        public void setVersion(Long version) {
            this.version = version;
        }
    }
}
