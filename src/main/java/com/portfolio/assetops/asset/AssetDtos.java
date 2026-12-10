package com.portfolio.assetops.asset;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.time.LocalDate;

/** Request/response shapes for sites and assets. Entities never leave the service layer. */
public final class AssetDtos {

    static final String CODE_PATTERN = "^[A-Za-z0-9][A-Za-z0-9-]{1,39}$";
    static final String CODE_MESSAGE = "must be 2-40 letters, digits or hyphens, starting with a letter or digit";

    private AssetDtos() {
    }

    public record SiteView(Long id, String code, String name) {

        public static SiteView from(Site site) {
            return new SiteView(site.getId(), site.getCode(), site.getName());
        }
    }

    public record AssetView(Long id, String assetCode, String name, Long siteId, String siteCode, String siteName,
                            AssetCategory category, Criticality criticality, AssetStatus status,
                            LocalDate commissionedOn, long version, Instant createdAt, Instant updatedAt) {

        public static AssetView from(Asset asset) {
            Site site = asset.getSite();
            return new AssetView(asset.getId(), asset.getAssetCode(), asset.getName(), site.getId(), site.getCode(),
                    site.getName(), asset.getCategory(), asset.getCriticality(), asset.getStatus(),
                    asset.getCommissionedOn(), asset.getVersion(), asset.getCreatedAt(), asset.getUpdatedAt());
        }
    }

    /** Search criteria; every field is optional. Bound from query parameters on both web and API. */
    public record AssetFilter(String q, Long siteId, AssetCategory category, Criticality criticality,
                              AssetStatus status) {

        public static AssetFilter empty() {
            return new AssetFilter(null, null, null, null, null);
        }
    }

    /** Create request (API JSON body and web form). New assets always start ACTIVE. */
    public static class AssetForm {

        @NotBlank
        @Pattern(regexp = CODE_PATTERN, message = CODE_MESSAGE)
        private String assetCode;

        @NotBlank
        @Size(max = 150)
        private String name;

        @NotNull
        private Long siteId;

        @NotNull
        private AssetCategory category;

        @NotNull
        private Criticality criticality;

        private LocalDate commissionedOn;

        public String getAssetCode() {
            return assetCode;
        }

        public void setAssetCode(String assetCode) {
            this.assetCode = assetCode;
        }

        public String getName() {
            return name;
        }

        public void setName(String name) {
            this.name = name;
        }

        public Long getSiteId() {
            return siteId;
        }

        public void setSiteId(Long siteId) {
            this.siteId = siteId;
        }

        public AssetCategory getCategory() {
            return category;
        }

        public void setCategory(AssetCategory category) {
            this.category = category;
        }

        public Criticality getCriticality() {
            return criticality;
        }

        public void setCriticality(Criticality criticality) {
            this.criticality = criticality;
        }

        public LocalDate getCommissionedOn() {
            return commissionedOn;
        }

        public void setCommissionedOn(LocalDate commissionedOn) {
            this.commissionedOn = commissionedOn;
        }
    }

    /**
     * Partial update (API {@code PATCH}). {@code null} means "leave unchanged". {@code version} is
     * mandatory: it is the version the client last read, and a mismatch is a 409. The asset code is
     * deliberately absent because it is immutable.
     */
    public record AssetPatch(
            @Size(max = 150) String name,
            Long siteId,
            AssetCategory category,
            Criticality criticality,
            AssetStatus status,
            LocalDate commissionedOn,
            @NotNull Long version) {
    }

    /** Web edit form: every field is submitted, so it maps to a full {@link AssetPatch}. */
    public static class AssetEditForm {

        @NotBlank
        @Size(max = 150)
        private String name;

        @NotNull
        private Long siteId;

        @NotNull
        private AssetCategory category;

        @NotNull
        private Criticality criticality;

        @NotNull
        private AssetStatus status;

        private LocalDate commissionedOn;

        private long version;

        public static AssetEditForm from(AssetView asset) {
            AssetEditForm form = new AssetEditForm();
            form.name = asset.name();
            form.siteId = asset.siteId();
            form.category = asset.category();
            form.criticality = asset.criticality();
            form.status = asset.status();
            form.commissionedOn = asset.commissionedOn();
            form.version = asset.version();
            return form;
        }

        public AssetPatch toPatch() {
            return new AssetPatch(name, siteId, category, criticality, status, commissionedOn, version);
        }

        public String getName() {
            return name;
        }

        public void setName(String name) {
            this.name = name;
        }

        public Long getSiteId() {
            return siteId;
        }

        public void setSiteId(Long siteId) {
            this.siteId = siteId;
        }

        public AssetCategory getCategory() {
            return category;
        }

        public void setCategory(AssetCategory category) {
            this.category = category;
        }

        public Criticality getCriticality() {
            return criticality;
        }

        public void setCriticality(Criticality criticality) {
            this.criticality = criticality;
        }

        public AssetStatus getStatus() {
            return status;
        }

        public void setStatus(AssetStatus status) {
            this.status = status;
        }

        public LocalDate getCommissionedOn() {
            return commissionedOn;
        }

        public void setCommissionedOn(LocalDate commissionedOn) {
            this.commissionedOn = commissionedOn;
        }

        public long getVersion() {
            return version;
        }

        public void setVersion(long version) {
            this.version = version;
        }
    }

    public static class SiteForm {

        @NotBlank
        @Pattern(regexp = "^[A-Za-z0-9][A-Za-z0-9-]{1,19}$",
                message = "must be 2-20 letters, digits or hyphens, starting with a letter or digit")
        private String code;

        @NotBlank
        @Size(max = 120)
        private String name;

        public String getCode() {
            return code;
        }

        public void setCode(String code) {
            this.code = code;
        }

        public String getName() {
            return name;
        }

        public void setName(String name) {
            this.name = name;
        }
    }
}
