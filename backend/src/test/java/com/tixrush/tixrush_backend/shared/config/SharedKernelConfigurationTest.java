package com.tixrush.tixrush_backend.shared.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.ZoneOffset;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

/**
 * Starts a minimal Spring application context containing only the shared kernel configuration, so no database,
 * datasource password or Flyway is needed.
 */
class SharedKernelConfigurationTest {

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withUserConfiguration(SharedKernelConfiguration.class);

    @Test
    void providesASingleInjectableUtcClock() {
        contextRunner.run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).hasSingleBean(Clock.class);
            assertThat(context.getBean(Clock.class).getZone()).isEqualTo(ZoneOffset.UTC);
        });
    }

    @Test
    void clockReportsCurrentSystemTime() {
        contextRunner.run(context -> {
            Clock clock = context.getBean(Clock.class);
            long before = System.currentTimeMillis();
            long now = clock.millis();
            long after = System.currentTimeMillis();
            assertThat(now).isBetween(before, after);
        });
    }

    @Test
    void registersRootConfigurationProperties() {
        contextRunner
                .withPropertyValues("tixrush.some-future-setting=ignored")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).hasSingleBean(TixrushProperties.class);
                });
    }
}
