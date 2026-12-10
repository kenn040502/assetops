package com.portfolio.assetops.asset;

import com.portfolio.assetops.common.AuditableEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import java.time.LocalDate;
import java.util.Locale;

@Entity
@Table(name = "assets")
public class Asset extends AuditableEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "site_id", nullable = false)
    private Site site;

    /** Business identifier printed on equipment tags; immutable once created. */
    @Column(name = "asset_code", nullable = false, unique = true, length = 40, updatable = false)
    private String assetCode;

    @Column(nullable = false, length = 150)
    private String name;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 30)
    private AssetCategory category;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 10)
    private Criticality criticality;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private AssetStatus status = AssetStatus.ACTIVE;

    @Column(name = "commissioned_on")
    private LocalDate commissionedOn;

    protected Asset() {
        // for JPA
    }

    public Asset(Site site, String assetCode, String name, AssetCategory category, Criticality criticality,
                 LocalDate commissionedOn) {
        this.site = site;
        this.assetCode = normalizeCode(assetCode);
        this.name = name.strip();
        this.category = category;
        this.criticality = criticality;
        this.commissionedOn = commissionedOn;
    }

    public static String normalizeCode(String code) {
        return code == null ? null : code.strip().toUpperCase(Locale.ROOT);
    }

    public boolean isRetired() {
        return status == AssetStatus.RETIRED;
    }

    // Mutators are package-private: only AssetService changes assets, after its rule checks.

    void rename(String name) {
        this.name = name.strip();
    }

    void moveTo(Site site) {
        this.site = site;
    }

    void classify(AssetCategory category, Criticality criticality) {
        this.category = category;
        this.criticality = criticality;
    }

    void changeStatus(AssetStatus status) {
        this.status = status;
    }

    void setCommissionedOn(LocalDate commissionedOn) {
        this.commissionedOn = commissionedOn;
    }

    public Long getId() {
        return id;
    }

    public Site getSite() {
        return site;
    }

    public String getAssetCode() {
        return assetCode;
    }

    public String getName() {
        return name;
    }

    public AssetCategory getCategory() {
        return category;
    }

    public Criticality getCriticality() {
        return criticality;
    }

    public AssetStatus getStatus() {
        return status;
    }

    public LocalDate getCommissionedOn() {
        return commissionedOn;
    }
}
