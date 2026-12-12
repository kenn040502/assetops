package com.portfolio.assetops;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.utility.DockerImageName;

/**
 * Real MySQL 8.4 for integration tests (no H2 substitute). Spring Boot wires the datasource
 * from the container via {@link ServiceConnection}; Flyway migrates it from empty on startup,
 * so every test run also verifies "migration from a clean instance".
 */
@TestConfiguration(proxyBeanMethods = false)
public class TestcontainersConfiguration {

    public static final String MYSQL_IMAGE = "mysql:8.4";

    @Bean
    @ServiceConnection
    @SuppressWarnings("resource") // a container bean is stopped by Spring when the context closes
    MySQLContainer<?> mysqlContainer() {
        return new MySQLContainer<>(DockerImageName.parse(MYSQL_IMAGE))
                .withUrlParam("connectionTimeZone", "UTC")
                .withUrlParam("forceConnectionTimeZoneToSession", "true");
    }
}
