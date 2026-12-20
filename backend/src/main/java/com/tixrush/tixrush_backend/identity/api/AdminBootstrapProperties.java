package com.tixrush.tixrush_backend.identity.api;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Optional first-administrator settings (T018), bound from {@code tixrush.identity.admin-bootstrap.*}, which
 * {@code application.properties} fills from {@code ADMIN_BOOTSTRAP_EMAIL} and {@code ADMIN_BOOTSTRAP_PASSWORD}.
 *
 * <p>Values are validated by {@link AdminBootstrapRunner}, not during binding, so a rejected value is never echoed by
 * Spring Boot's bind-failure report. {@link #toString()} never shows the password.
 *
 * @param email    administrator email; blank = not configured
 * @param password administrator password; blank = not configured
 */
@ConfigurationProperties(prefix = "tixrush.identity.admin-bootstrap")
public record AdminBootstrapProperties(String email, String password) {

    boolean emailConfigured() {
        return email != null && !email.isBlank();
    }

    boolean passwordConfigured() {
        return password != null && !password.isBlank();
    }

    @Override
    public String toString() {
        return "AdminBootstrapProperties[email=" + (emailConfigured() ? email.strip() : "<not set>") + ", password="
                + (passwordConfigured() ? "<hidden>" : "<not set>") + "]";
    }
}
