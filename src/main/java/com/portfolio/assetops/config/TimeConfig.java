package com.portfolio.assetops.config;

import java.time.Clock;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * A single injectable UTC clock so that time-dependent rules (overdue, scheduling)
 * can be tested deterministically with {@link Clock#fixed}.
 */
@Configuration(proxyBeanMethods = false)
public class TimeConfig {

    @Bean
    Clock clock() {
        return Clock.systemUTC();
    }
}
