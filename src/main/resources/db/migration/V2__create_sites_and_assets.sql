-- Phase 2: sites and the asset register.
-- Assets are never deleted: they are retired (status RETIRED) so that work orders,
-- plans and inspections that reference them keep their integrity.

CREATE TABLE sites (
    id         BIGINT       NOT NULL AUTO_INCREMENT,
    code       VARCHAR(20)  NOT NULL,
    name       VARCHAR(120) NOT NULL,
    created_at DATETIME(6)  NOT NULL,
    CONSTRAINT pk_sites PRIMARY KEY (id),
    CONSTRAINT uk_sites_code UNIQUE (code)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

CREATE TABLE assets (
    id              BIGINT       NOT NULL AUTO_INCREMENT,
    site_id         BIGINT       NOT NULL,
    asset_code      VARCHAR(40)  NOT NULL,
    name            VARCHAR(150) NOT NULL,
    category        VARCHAR(30)  NOT NULL,
    criticality     VARCHAR(10)  NOT NULL,
    status          VARCHAR(20)  NOT NULL,
    commissioned_on DATE         NULL,
    created_at      DATETIME(6)  NOT NULL,
    updated_at      DATETIME(6)  NOT NULL,
    version         BIGINT       NOT NULL DEFAULT 0,
    CONSTRAINT pk_assets PRIMARY KEY (id),
    -- Case-insensitive collation: 'p-101' and 'P-101' collide here too, not only in the application.
    CONSTRAINT uk_assets_asset_code UNIQUE (asset_code),
    CONSTRAINT fk_assets_site FOREIGN KEY (site_id) REFERENCES sites (id),
    CONSTRAINT ck_assets_category CHECK (category IN
        ('PUMP', 'COMPRESSOR', 'GENERATOR', 'PRESSURE_SENSOR', 'VALVE', 'MOTOR', 'HEAT_EXCHANGER', 'OTHER')),
    CONSTRAINT ck_assets_criticality CHECK (criticality IN ('LOW', 'MEDIUM', 'HIGH', 'CRITICAL')),
    CONSTRAINT ck_assets_status CHECK (status IN ('ACTIVE', 'OUT_OF_SERVICE', 'RETIRED'))
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

-- Supports "assets at site X with status Y" (dashboard, filters); also serves the site FK.
CREATE INDEX ix_assets_site_status ON assets (site_id, status);
CREATE INDEX ix_assets_status ON assets (status);
