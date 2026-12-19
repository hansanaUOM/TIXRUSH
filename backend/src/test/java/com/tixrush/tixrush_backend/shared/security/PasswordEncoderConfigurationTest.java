package com.tixrush.tixrush_backend.shared.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import java.nio.charset.StandardCharsets;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.security.crypto.password.DelegatingPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;

/**
 * The application's {@link PasswordEncoder} bean (no database, no web layer). The fit of the encoded value into
 * {@code users.password_hash} is checked from the identity side in {@code PasswordHashColumnFitTest}.
 * Test-only passwords; neither raw nor encoded values are printed.
 */
@ExtendWith(OutputCaptureExtension.class)
class PasswordEncoderConfigurationTest {

    private static final String RAW = "test-only-Passw0rd!";

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withUserConfiguration(PasswordEncoderConfiguration.class);

    @Test
    void providesExactlyOneDelegatingPasswordEncoder() {
        contextRunner.run(context -> {
            assertThat(context).hasSingleBean(PasswordEncoder.class);
            assertThat(context.getBean(PasswordEncoder.class)).isInstanceOf(DelegatingPasswordEncoder.class);
        });
    }

    @Test
    void encodesWithTheBcryptIdAndAFixedLength() {
        PasswordEncoder encoder = new PasswordEncoderConfiguration().passwordEncoder();

        String encoded = encoder.encode(RAW);

        assertThat(encoded).startsWith("{bcrypt}$2a$10$").doesNotContain(RAW);
        assertThat(encoded).hasSize(PasswordEncoderConfiguration.MAX_ENCODED_LENGTH);
    }

    @Test
    void maximumLengthHoldsForShortLongAndMultiByteInputs() {
        PasswordEncoder encoder = new PasswordEncoderConfiguration().passwordEncoder();
        String seventyTwoBytes = "é".repeat(36);
        assertThat(seventyTwoBytes.getBytes(StandardCharsets.UTF_8)).hasSize(72);

        for (String raw : new String[] {"x", "test-only-" + "p".repeat(62), seventyTwoBytes}) {
            assertThat(encoder.encode(raw)).hasSize(PasswordEncoderConfiguration.MAX_ENCODED_LENGTH);
        }
    }

    @Test
    void matchesTheRightPasswordOnlyAndSaltsEachEncoding() {
        PasswordEncoder encoder = new PasswordEncoderConfiguration().passwordEncoder();

        String first = encoder.encode(RAW);
        String second = encoder.encode(RAW);

        assertThat(first).isNotEqualTo(second);
        assertThat(encoder.matches(RAW, first)).isTrue();
        assertThat(encoder.matches(RAW, second)).isTrue();
        assertThat(encoder.matches("test-only-wrong", first)).isFalse();
        assertThat(encoder.upgradeEncoding(first)).isFalse();
    }

    @Test
    void legacyAndPlainTextIdsAreNotAccepted() {
        PasswordEncoder encoder = new PasswordEncoderConfiguration().passwordEncoder();

        for (String stored : new String[] {"{noop}" + RAW, "{MD5}0123456789abcdef0123456789abcdef", RAW}) {
            assertThatIllegalArgumentException().isThrownBy(() -> encoder.matches(RAW, stored))
                    .satisfies(ex -> assertThat(ex.getMessage()).doesNotContain(RAW));
        }
    }

    @Test
    void passwordsOver72BytesAreRejectedWithoutRevealingThem() {
        PasswordEncoder encoder = new PasswordEncoderConfiguration().passwordEncoder();
        String tooLong = "test-only-" + "é".repeat(32); // 10 + 64 = 74 bytes, but only 42 characters

        assertThatIllegalArgumentException().isThrownBy(() -> encoder.encode(tooLong))
                .withMessageContaining("72 bytes")
                .satisfies(ex -> assertThat(ex.getMessage()).doesNotContain("test-only-"));
    }

    @Test
    void encodingAndMatchingLogNothing(CapturedOutput output) {
        contextRunner.run(context -> {
            PasswordEncoder encoder = context.getBean(PasswordEncoder.class);
            String encoded = encoder.encode(RAW);
            encoder.matches(RAW, encoded);
            encoder.matches("test-only-wrong", encoded);

            assertThat(output.getAll()).doesNotContain(RAW).doesNotContain(encoded)
                    .doesNotContain(encoded.substring("{bcrypt}".length()));
        });
    }
}
