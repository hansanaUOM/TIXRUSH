package com.tixrush.tixrush_backend.shared.web;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.util.Map;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.LoggerContext;
import ch.qos.logback.classic.spi.LoggingEvent;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.logging.logback.StructuredLogEncoder;
import org.springframework.core.env.Environment;
import org.springframework.mock.env.MockEnvironment;

/**
 * Proves that Spring Boot's built-in structured (JSON) log formats, selectable with {@code LOG_STRUCTURED_FORMAT},
 * write the {@code correlationId} MDC entry. Uses a private Logback context so the application's global logging
 * configuration is not changed for other tests. Switching the real console output is Spring Boot's own behaviour and
 * is checked by running the application (see T011 notes).
 */
class StructuredLoggingFormatTest {

    @ParameterizedTest
    @ValueSource(strings = {"logstash", "ecs"})
    void jsonRecordContainsCorrelationIdAndStandardFields(String format) {
        LoggerContext context = new LoggerContext();
        context.putObject(Environment.class.getName(), new MockEnvironment());
        StructuredLogEncoder encoder = new StructuredLogEncoder();
        encoder.setContext(context);
        encoder.setFormat(format);
        encoder.start();

        LoggingEvent event = new LoggingEvent(StructuredLoggingFormatTest.class.getName(),
                context.getLogger("com.tixrush.example"), Level.INFO, "reservation created", null, null);
        event.setMDCPropertyMap(Map.of(CorrelationIdFilter.MDC_KEY, "demo-123"));

        String json = new String(encoder.encode(event), StandardCharsets.UTF_8).trim();

        assertThat(json).startsWith("{").endsWith("}")
                .contains("\"correlationId\":\"demo-123\"")
                .contains("\"message\":\"reservation created\"")
                .contains("com.tixrush.example")
                .contains("INFO")
                .contains("@timestamp");
        encoder.stop();
    }
}
