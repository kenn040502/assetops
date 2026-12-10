package com.portfolio.assetops.asset;

public enum AssetCategory {
    PUMP("Pump"),
    COMPRESSOR("Compressor"),
    GENERATOR("Generator"),
    PRESSURE_SENSOR("Pressure sensor"),
    VALVE("Valve"),
    MOTOR("Motor"),
    HEAT_EXCHANGER("Heat exchanger"),
    OTHER("Other");

    private final String label;

    AssetCategory(String label) {
        this.label = label;
    }

    public String label() {
        return label;
    }
}
