package com.tixrush.tixrush_backend;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.ZoneOffset;

import com.tixrush.tixrush_backend.testsupport.MySqlIntegrationTest;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;

/**
 * Full application context against MySQL (formerly {@code TixrushBackendApplicationTests#contextLoads}, which ran
 * in the unit-test phase although it needs a database).
 */
@MySqlIntegrationTest
class TixrushBackendApplicationIT {

    @Autowired
    private ApplicationContext context;

    @Test
    void contextLoads() {
    }

    @Test
    void fullContextProvidesTheSharedUtcClock() {
        assertThat(context.getBeansOfType(Clock.class)).hasSize(1);
        assertThat(context.getBean(Clock.class).getZone()).isEqualTo(ZoneOffset.UTC);
    }
}
