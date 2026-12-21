package com.tixrush.tixrush_backend.shared.config;

import java.util.Currency;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Root of the application's own non-secret settings, bound from the {@code tixrush} prefix (plan §5.2).
 *
 * <p>Conventions (decision D-25):
 * <ul>
 *   <li>Settings are immutable, typed records (e.g. {@code java.time.Duration}, {@code int}), bound once at startup.
 *       Defaults belong in the record, not scattered across {@code @Value} annotations.</li>
 *   <li>This record holds only cross-cutting settings. A module's own settings live in a record inside that module,
 *       bound from {@code tixrush.<module>.*} (for example {@code tixrush.reservation.hold-duration}) and registered
 *       with {@code @EnableConfigurationProperties} in that module, so the shared kernel never depends on a business
 *       module.</li>
 *   <li>Invalid values must fail startup: validate in the record's compact constructor or, once the Bean Validation
 *       starter exists (T010), with {@code @Validated} and constraint annotations.</li>
 *   <li>Secrets are never bound here; they come from environment variables (plan §5.2).</li>
 * </ul>
 *
 * @param currency {@code tixrush.currency}: the single platform currency of every price and amount (decision D-10,
 *                 Q-02 resolved in T021), an ISO 4217 code. Cross-cutting because catalog prices, reservation and order
 *                 snapshots and payments all use it; amounts carry no currency column. Default {@code LKR}. Startup
 *                 fails for an unknown code, or for a currency whose minor unit does not fit the {@code DECIMAL(12,2)}
 *                 money columns (more than two decimal places, e.g. {@code KWD}, or none defined, e.g. {@code XAU}).
 *                 Changing it does not convert stored amounts, so choose it before real data exists.
 */
@ConfigurationProperties(prefix = "tixrush")
public record TixrushProperties(Currency currency) {

    /** Platform currency when {@code tixrush.currency} is not set. */
    public static final Currency DEFAULT_CURRENCY = Currency.getInstance("LKR");

    /** Decimal places of the money columns ({@code DECIMAL(12,2)}). */
    static final int MONEY_SCALE = 2;

    public TixrushProperties {
        if (currency == null) {
            currency = DEFAULT_CURRENCY;
        }
        int fractionDigits = currency.getDefaultFractionDigits();
        if (fractionDigits < 0 || fractionDigits > MONEY_SCALE) {
            throw new IllegalArgumentException("tixrush.currency " + currency.getCurrencyCode()
                    + " is not supported: its minor unit must have 0 to " + MONEY_SCALE + " decimal places");
        }
    }
}
