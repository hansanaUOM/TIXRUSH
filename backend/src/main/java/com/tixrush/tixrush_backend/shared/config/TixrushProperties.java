package com.tixrush.tixrush_backend.shared.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Root of the application's own non-secret settings, bound from the {@code tixrush.*} prefix (plan §5.2).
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
 * <p>No cross-cutting setting is needed yet, so the record has no components. The task that introduces the first
 * one adds it here, documents it in {@code application.properties} and the plan, and tests its binding.
 */
@ConfigurationProperties(prefix = "tixrush")
public record TixrushProperties() {
}
