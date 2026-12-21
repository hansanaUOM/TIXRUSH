package com.tixrush.tixrush_backend.shared.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Currency;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

/**
 * T021 (Q-02): binding and validation of {@code tixrush.currency}, in a minimal context without a database.
 */
class TixrushPropertiesTest {

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withUserConfiguration(SharedKernelConfiguration.class);

    @Test
    void currencyDefaultsToLkrWhenNotConfigured() {
        contextRunner.run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context.getBean(TixrushProperties.class).currency().getCurrencyCode()).isEqualTo("LKR");
        });
    }

    @Test
    void currencyIsBoundFromAnIsoCode() {
        contextRunner.withPropertyValues("tixrush.currency=USD").run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context.getBean(TixrushProperties.class).currency()).isEqualTo(Currency.getInstance("USD"));
        });
    }

    @Test
    void currencyWithoutDecimalPlacesIsAccepted() {
        contextRunner.withPropertyValues("tixrush.currency=JPY").run(context -> assertThat(context).hasNotFailed());
    }

    @Test
    void unknownCurrencyCodeFailsStartup() {
        contextRunner.withPropertyValues("tixrush.currency=ABC").run(context -> assertThat(context).hasFailed());
    }

    @Test
    void currencyWithThreeDecimalPlacesFailsStartupWithAClearMessage() {
        contextRunner.withPropertyValues("tixrush.currency=KWD").run(context -> {
            assertThat(context).hasFailed();
            assertThat(context.getStartupFailure()).rootCause()
                    .hasMessageContaining("tixrush.currency KWD is not supported");
        });
    }

    @Test
    void recordDefaultsAndValidatesWithoutSpring() {
        assertThat(new TixrushProperties(null).currency()).isEqualTo(TixrushProperties.DEFAULT_CURRENCY);
        assertThatThrownBy(() -> new TixrushProperties(Currency.getInstance("XAU")))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
