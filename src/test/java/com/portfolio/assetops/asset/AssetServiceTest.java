package com.portfolio.assetops.asset;

import static org.mockito.Mockito.mock;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.portfolio.assetops.asset.AssetDtos.AssetFilter;
import com.portfolio.assetops.asset.AssetDtos.AssetForm;
import com.portfolio.assetops.asset.AssetDtos.AssetPatch;
import com.portfolio.assetops.audit.AuditService;
import com.portfolio.assetops.common.BusinessCalendar;
import com.portfolio.assetops.common.BusinessRuleException;
import com.portfolio.assetops.common.ConflictException;
import com.portfolio.assetops.config.AssetOpsProperties;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.test.util.ReflectionTestUtils;

@ExtendWith(MockitoExtension.class)
class AssetServiceTest {

    @Mock
    AssetRepository assets;
    @Mock
    SiteRepository sites;

    AssetService service;
    Site site = new Site("NBK", "Northbank");

    @BeforeEach
    void setUp() {
        // 2026-12-10T17:00Z is already 11 December in Asia/Kuching.
        Clock clock = Clock.fixed(Instant.parse("2026-12-10T17:00:00Z"), ZoneOffset.UTC);
        BusinessCalendar calendar = new BusinessCalendar(clock,
                new AssetOpsProperties(ZoneId.of("Asia/Kuching"), new AssetOpsProperties.Demo(null),
                AssetOpsProperties.Maintenance.defaults()));
        service = new AssetService(assets, sites, calendar, mock(AuditService.class));
        ReflectionTestUtils.setField(site, "id", 1L);
    }

    @Test
    void createNormalisesCodeAndRejectsDuplicatesBeforeInsert() {
        when(assets.existsByAssetCode("NBK-P-101")).thenReturn(true);

        assertThatThrownBy(() -> service.create(form(" nbk-p-101 ", null))).isInstanceOf(ConflictException.class);
        verify(assets, never()).saveAndFlush(any());
    }

    @Test
    void uniqueKeyViolationFromARaceBecomesAConflict() {
        when(sites.findById(1L)).thenReturn(Optional.of(site));
        when(assets.saveAndFlush(any())).thenThrow(new DataIntegrityViolationException("uk_assets_asset_code"));

        assertThatThrownBy(() -> service.create(form("NBK-P-101", null))).isInstanceOf(ConflictException.class);
    }

    @Test
    void commissioningDateUsesTheBusinessTimezoneForToday() {
        when(sites.findById(1L)).thenReturn(Optional.of(site));
        when(assets.saveAndFlush(any())).thenAnswer(inv -> inv.getArgument(0));

        // 11 Dec is "today" in Kuching even though UTC is still on 10 Dec: allowed.
        assertThat(service.create(form("NBK-P-101", LocalDate.of(2026, 12, 11))).commissionedOn())
                .isEqualTo(LocalDate.of(2026, 12, 11));
        assertThatThrownBy(() -> service.create(form("NBK-P-102", LocalDate.of(2026, 12, 12))))
                .isInstanceOf(BusinessRuleException.class).extracting("field").isEqualTo("commissionedOn");
    }

    @Test
    void unknownSiteIsAnInputError() {
        when(sites.findById(1L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.create(form("NBK-P-101", null)))
                .isInstanceOf(BusinessRuleException.class).extracting("field").isEqualTo("siteId");
    }

    @Test
    void retiredAssetsCannotBeChanged() {
        Asset asset = asset();
        asset.changeStatus(AssetStatus.RETIRED);
        when(assets.findWithSiteById(5L)).thenReturn(Optional.of(asset));

        assertThatThrownBy(() -> service.update(5L, patch(AssetStatus.ACTIVE, 0L)))
                .isInstanceOf(ConflictException.class);
        assertThat(asset.getStatus()).isEqualTo(AssetStatus.RETIRED);
    }

    @Test
    void staleVersionIsRejectedBeforeAnyChange() {
        Asset asset = asset();
        when(assets.findWithSiteById(5L)).thenReturn(Optional.of(asset));

        assertThatThrownBy(() -> service.update(5L, patch(AssetStatus.OUT_OF_SERVICE, 3L)))
                .isInstanceOf(ObjectOptimisticLockingFailureException.class);
        assertThat(asset.getStatus()).isEqualTo(AssetStatus.ACTIVE);
    }

    @Test
    void nullPatchFieldsLeaveValuesUnchanged() {
        Asset asset = asset();
        when(assets.findWithSiteById(5L)).thenReturn(Optional.of(asset));

        service.update(5L, new AssetPatch(null, null, null, Criticality.CRITICAL, null, null, 0L));

        assertThat(asset.getName()).isEqualTo("Feed pump");
        assertThat(asset.getCategory()).isEqualTo(AssetCategory.PUMP);
        assertThat(asset.getCriticality()).isEqualTo(Criticality.CRITICAL);
    }

    @Test
    void blankNameInPatchIsRejected() {
        when(assets.findWithSiteById(5L)).thenReturn(Optional.of(asset()));

        assertThatThrownBy(() -> service.update(5L, new AssetPatch("  ", null, null, null, null, null, 0L)))
                .isInstanceOf(BusinessRuleException.class).extracting("field").isEqualTo("name");
    }

    @Test
    void likeEscapingNeutralisesWildcards() {
        assertThat(AssetSpecifications.escapeLike("50%_a\\b")).isEqualTo("50\\%\\_a\\\\b");
    }

    @Test
    void pageBaseKeepsOnlyActiveFilters() {
        String url = AssetWebController.pageBase(
                new AssetFilter("pump a&b=c", 3L, null, Criticality.HIGH, null), null, "name,asc");
        assertThat(url).isEqualTo("/assets?q=pump%20a%26b%3Dc&siteId=3&criticality=HIGH&sort=name,asc");
        assertThat(AssetWebController.pageBase(AssetFilter.empty(), null, null)).isEqualTo("/assets");
    }

    private Asset asset() {
        return new Asset(site, "NBK-P-101", "Feed pump", AssetCategory.PUMP, Criticality.HIGH, null);
    }

    private static AssetPatch patch(AssetStatus status, long version) {
        return new AssetPatch(null, null, null, null, status, null, version);
    }

    private static AssetForm form(String code, LocalDate commissionedOn) {
        AssetForm form = new AssetForm();
        form.setAssetCode(code);
        form.setName("Feed pump");
        form.setSiteId(1L);
        form.setCategory(AssetCategory.PUMP);
        form.setCriticality(Criticality.HIGH);
        form.setCommissionedOn(commissionedOn);
        return form;
    }
}
