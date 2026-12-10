package com.portfolio.assetops;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.boot.web.servlet.support.SpringBootServletInitializer;

/**
 * Entry point for both deployment modes:
 * <ul>
 *   <li>executable WAR: {@code java -jar assetops.war} (embedded Tomcat)</li>
 *   <li>external Tomcat 10.1: drop the WAR into {@code webapps/}; Tomcat calls {@link #configure}</li>
 * </ul>
 */
@SpringBootApplication
@ConfigurationPropertiesScan
public class AssetOpsApplication extends SpringBootServletInitializer {

    public static void main(String[] args) {
        SpringApplication.run(AssetOpsApplication.class, args);
    }

    @Override
    protected SpringApplicationBuilder configure(SpringApplicationBuilder builder) {
        return builder.sources(AssetOpsApplication.class);
    }
}
