package com.tixrush.tixrush_backend.shared.security;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.env.PropertiesPropertySourceLoader;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.PropertySource;
import org.springframework.core.io.ClassPathResource;

/**
 * Binding of {@code tixrush.cors.allowed-origins} from {@code CORS_ALLOWED_ORIGINS}, using the real
 * {@code application.properties} placeholder (no database, no web layer).
 */
class CorsPropertiesTest {

    @Configuration(proxyBeanMethods = false)
    @EnableConfigurationProperties(CorsProperties.class)
    static class Config {
    }

    private static ApplicationContextRunner runnerWithEnvironment(Map<String, Object> environment) {
        return new ApplicationContextRunner()
                .withUserConfiguration(Config.class)
                .withInitializer(context -> {
                    var sources = context.getEnvironment().getPropertySources();
                    sources.addFirst(new MapPropertySource("fakeEnvironment", environment));
                    sources.addLast(applicationProperties());
                });
    }

    private static PropertySource<?> applicationProperties() {
        try {
            return new PropertiesPropertySourceLoader()
                    .load("application.properties", new ClassPathResource("application.properties")).getFirst();
        } catch (IOException ex) {
            throw new IllegalStateException(ex);
        }
    }

    @Test
    void defaultsToTheLocalFrontendWhenTheVariableIsNotSet() {
        runnerWithEnvironment(Map.of()).run(context ->
                assertThat(context.getBean(CorsProperties.class).allowedOrigins()).containsExactly("http://localhost:3000"));
    }

    @Test
    void recordDefaultMatchesTheDocumentedDefault() {
        new ApplicationContextRunner().withUserConfiguration(Config.class).run(context ->
                assertThat(context.getBean(CorsProperties.class).allowedOrigins())
                        .containsExactly(CorsProperties.DEFAULT_ALLOWED_ORIGIN));
    }

    @Test
    void readsACommaSeparatedListAndTrimsEachEntry() {
        runnerWithEnvironment(Map.of("CORS_ALLOWED_ORIGINS",
                "  http://localhost:3000 ,https://app.example.test:8443,   HTTPS://Shop.Example.test/ "))
                .run(context -> assertThat(context.getBean(CorsProperties.class).allowedOrigins()).containsExactly(
                        "http://localhost:3000", "https://app.example.test:8443", "https://shop.example.test"));
    }

    @Test
    void emptyValueMeansNoCrossOriginAccess() {
        runnerWithEnvironment(Map.of("CORS_ALLOWED_ORIGINS", ""))
                .run(context -> assertThat(context.getBean(CorsProperties.class).allowedOrigins()).isEmpty());
    }

    @ParameterizedTest
    @ValueSource(strings = {"*", "https://*.example.test", "http://localhost:3000,*", "localhost:3000",
            "ftp://files.example.test", "http://localhost:3000/app", "https://example.test?x=1",
            "https://user:pw@example.test", "http://localhost:3000,,https://a.example.test", "not an origin"})
    void invalidOriginsFailStartup(String value) {
        runnerWithEnvironment(Map.of("CORS_ALLOWED_ORIGINS", value)).run(context -> {
            assertThat(context).hasFailed();
            assertThat(context.getStartupFailure()).rootCause()
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("CORS_ALLOWED_ORIGINS");
        });
    }

    @Test
    void recordIsImmutable() {
        CorsProperties properties = new CorsProperties(new java.util.ArrayList<>(List.of("http://a.example.test")));
        assertThat(properties.allowedOrigins()).isUnmodifiable();
    }
}
