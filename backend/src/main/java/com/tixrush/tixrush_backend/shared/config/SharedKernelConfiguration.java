package com.tixrush.tixrush_backend.shared.config;

import java.time.Clock;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Shared kernel beans used by every module.
 *
 * <p>{@link Clock}: the single source of "now" for the application (decision D-11). Code that needs the current
 * time injects this bean and calls {@code Instant.now(clock)} instead of {@code Instant.now()} or creating its own
 * clock, so all timestamps are UTC and tests can control time. Unit tests pass a {@code Clock.fixed(...)} to the class
 * under test directly; Spring tests can replace this bean (for example with {@code @TestBean} or {@code @MockitoBean}).
 *
 * <p>{@link TixrushProperties}: registers the root {@code tixrush.*} configuration properties.
 */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(TixrushProperties.class)
public class SharedKernelConfiguration {

    @Bean
    Clock clock() {
        return Clock.systemUTC();
    }
}
