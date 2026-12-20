package com.tixrush.tixrush_backend.shared.security;

import static org.assertj.core.api.Assertions.assertThat;

import java.security.SecureRandom;
import java.time.Duration;
import java.util.Base64;

import javax.crypto.SecretKey;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtEncoder;

/**
 * Startup validation of {@code JWT_SECRET} ({@code tixrush.jwt.secret}) and the token TTL. Uses
 * {@link ApplicationContextRunner}, which does not apply the test suite's random-key initializer, so the secret is
 * exactly what each test sets. Secrets here are random per run; none is committed.
 */
@ExtendWith(OutputCaptureExtension.class)
class JwtConfigurationTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withUserConfiguration(JwtConfiguration.class);

    private static String randomBase64(int bytes) {
        byte[] key = new byte[bytes];
        new SecureRandom().nextBytes(key);
        return Base64.getEncoder().encodeToString(key);
    }

    @Test
    void validSecretProvidesKeyEncoderAndDecoderWithDefaultTtl() {
        runner.withPropertyValues("tixrush.jwt.secret=" + randomBase64(32)).run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).hasSingleBean(JwtEncoder.class).hasSingleBean(JwtDecoder.class);
            assertThat(context.getBean(SecretKey.class).getAlgorithm()).isEqualTo("HmacSHA256");
            assertThat(context.getBean(SecretKey.class).getEncoded()).hasSize(32);
            assertThat(context.getBean(JwtProperties.class).accessTokenTtl()).isEqualTo(Duration.ofMinutes(60));
        });
    }

    @Test
    void longerSecretsAndSurroundingWhitespaceAreAccepted() {
        runner.withPropertyValues("tixrush.jwt.secret=  " + randomBase64(64) + "  ")
                .run(context -> assertThat(context.getBean(SecretKey.class).getEncoded()).hasSize(64));
    }

    @Test
    void missingSecretPreventsStartup() {
        runner.run(context -> assertStartupFailure(context.getStartupFailure(), "JWT signing key is not configured"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "   "})
    void blankSecretPreventsStartup(String blank) {
        runner.withPropertyValues("tixrush.jwt.secret=" + blank)
                .run(context -> assertStartupFailure(context.getStartupFailure(), "JWT signing key is not configured"));
    }

    @Test
    void nonBase64SecretPreventsStartupWithoutRevealingIt(CapturedOutput output) {
        String secret = "this is not base64!!-test-only-" + randomBase64(8);
        runner.withPropertyValues("tixrush.jwt.secret=" + secret).run(context -> {
            assertStartupFailure(context.getStartupFailure(), "JWT_SECRET is not valid base64");
            assertThat(output.getAll()).doesNotContain(secret);
        });
    }

    @Test
    void secretShorterThan32BytesPreventsStartupWithoutRevealingIt(CapturedOutput output) {
        String secret = randomBase64(31);
        runner.withPropertyValues("tixrush.jwt.secret=" + secret).run(context -> {
            assertStartupFailure(context.getStartupFailure(), "JWT_SECRET is too short");
            assertThat(context.getStartupFailure()).rootCause().hasMessageNotContaining(secret);
            assertThat(output.getAll()).doesNotContain(secret);
        });
    }

    @ParameterizedTest
    @ValueSource(strings = {"PT0S", "-PT1M", "PT25H"})
    void invalidTtlPreventsStartup(String ttl) {
        runner.withPropertyValues("tixrush.jwt.secret=" + randomBase64(32), "tixrush.jwt.access-token-ttl=" + ttl)
                .run(context -> assertThat(context).hasFailed());
    }

    @Test
    void configuredTtlIsUsed() {
        runner.withPropertyValues("tixrush.jwt.secret=" + randomBase64(32), "tixrush.jwt.access-token-ttl=PT15M")
                .run(context -> assertThat(context.getBean(JwtProperties.class).accessTokenTtl())
                        .isEqualTo(Duration.ofMinutes(15)));
    }

    @Test
    void propertiesToStringNeverShowsTheSecret() {
        String secret = randomBase64(32);
        assertThat(new JwtProperties(secret, Duration.ofMinutes(60)).toString())
                .doesNotContain(secret).contains("<hidden>");
        assertThat(new JwtProperties(null, Duration.ofMinutes(60)).toString()).contains("<not set>");
    }

    private static void assertStartupFailure(Throwable failure, String expectedMessage) {
        assertThat(failure).isNotNull();
        assertThat(failure).rootCause().isInstanceOf(IllegalStateException.class)
                .hasMessageContaining(expectedMessage)
                .hasMessageContaining("JWT_SECRET");
    }
}
