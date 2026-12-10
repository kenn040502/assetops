package com.portfolio.assetops.asset;

import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Fictional sites and equipment for the {@code demo} profile. Runs only when no sites exist,
 * so it never mixes with real data and is safe to run on every start.
 */
@Component
@Profile("demo")
@Order(2)
public class AssetDemoData implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(AssetDemoData.class);

    private record DemoSite(String code, String name) {
    }

    private record DemoAsset(String site, String code, String name, AssetCategory category, Criticality criticality,
                             AssetStatus status, LocalDate commissionedOn) {
    }

    private static final List<DemoSite> SITES = List.of(
            new DemoSite("NBK", "Northbank Processing Plant"),
            new DemoSite("RSP", "Riverside Pump Station"),
            new DemoSite("EFC", "Eastfield Compression Hub"));

    private static final List<DemoAsset> ASSETS = List.of(
            new DemoAsset("NBK", "NBK-P-101", "Feed water centrifugal pump A", AssetCategory.PUMP, Criticality.CRITICAL, AssetStatus.ACTIVE, LocalDate.of(2016, 3, 14)),
            new DemoAsset("NBK", "NBK-P-102", "Feed water centrifugal pump B", AssetCategory.PUMP, Criticality.CRITICAL, AssetStatus.ACTIVE, LocalDate.of(2016, 3, 14)),
            new DemoAsset("NBK", "NBK-G-201", "Standby diesel generator", AssetCategory.GENERATOR, Criticality.HIGH, AssetStatus.ACTIVE, LocalDate.of(2018, 7, 2)),
            new DemoAsset("NBK", "NBK-PT-301", "Separator inlet pressure transmitter", AssetCategory.PRESSURE_SENSOR, Criticality.HIGH, AssetStatus.ACTIVE, LocalDate.of(2020, 1, 20)),
            new DemoAsset("NBK", "NBK-HX-401", "Process cooler heat exchanger", AssetCategory.HEAT_EXCHANGER, Criticality.MEDIUM, AssetStatus.OUT_OF_SERVICE, LocalDate.of(2012, 9, 5)),
            new DemoAsset("RSP", "RSP-P-110", "Transfer centrifugal pump", AssetCategory.PUMP, Criticality.HIGH, AssetStatus.ACTIVE, LocalDate.of(2019, 5, 11)),
            new DemoAsset("RSP", "RSP-P-111", "Sump drainage pump", AssetCategory.PUMP, Criticality.LOW, AssetStatus.ACTIVE, LocalDate.of(2021, 11, 30)),
            new DemoAsset("RSP", "RSP-V-120", "Discharge isolation valve", AssetCategory.VALVE, Criticality.MEDIUM, AssetStatus.ACTIVE, LocalDate.of(2019, 5, 11)),
            new DemoAsset("RSP", "RSP-M-130", "Pump drive motor (legacy)", AssetCategory.MOTOR, Criticality.LOW, AssetStatus.RETIRED, LocalDate.of(2005, 2, 1)),
            new DemoAsset("EFC", "EFC-C-501", "Gas compressor train 1", AssetCategory.COMPRESSOR, Criticality.CRITICAL, AssetStatus.ACTIVE, LocalDate.of(2017, 10, 9)),
            new DemoAsset("EFC", "EFC-C-502", "Instrument air compressor", AssetCategory.COMPRESSOR, Criticality.MEDIUM, AssetStatus.ACTIVE, LocalDate.of(2022, 4, 18)),
            new DemoAsset("EFC", "EFC-PT-510", "Suction pressure transmitter", AssetCategory.PRESSURE_SENSOR, Criticality.HIGH, AssetStatus.ACTIVE, LocalDate.of(2023, 6, 6)),
            new DemoAsset("EFC", "EFC-G-520", "Gas turbine generator", AssetCategory.GENERATOR, Criticality.CRITICAL, AssetStatus.ACTIVE, LocalDate.of(2015, 8, 24)));

    private final SiteRepository sites;
    private final AssetRepository assets;

    public AssetDemoData(SiteRepository sites, AssetRepository assets) {
        this.sites = sites;
        this.assets = assets;
    }

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        if (sites.count() > 0) {
            log.info("Demo assets: sites already present, skipping");
            return;
        }
        Map<String, Site> byCode = new HashMap<>();
        for (DemoSite s : SITES) {
            byCode.put(s.code(), sites.save(new Site(s.code(), s.name())));
        }
        for (DemoAsset a : ASSETS) {
            Asset asset = new Asset(byCode.get(a.site()), a.code(), a.name(), a.category(), a.criticality(),
                    a.commissionedOn());
            asset.changeStatus(a.status());
            assets.save(asset);
        }
        log.info("Demo assets: {} sites and {} assets created", SITES.size(), ASSETS.size());
    }
}
