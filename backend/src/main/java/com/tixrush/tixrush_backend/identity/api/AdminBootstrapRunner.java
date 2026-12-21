package com.tixrush.tixrush_backend.identity.api;

import java.util.Set;
import java.util.TreeSet;

import com.tixrush.tixrush_backend.identity.application.AdminBootstrapService;
import com.tixrush.tixrush_backend.identity.domain.EmailAddress;

import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validator;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * Startup entry point of the admin bootstrap (T018): reads {@link AdminBootstrapProperties}, validates them like a
 * registration request, and hands them to {@link AdminBootstrapService}. It lives in {@code api} because, like a
 * controller, it is an inbound adapter that validates external input, and it reuses {@link RegisterRequest}'s exact
 * email and password constraints (format, 254 characters after normalisation, 8+ characters, at most 72 UTF-8 bytes).
 *
 * <ul>
 *   <li>Neither variable set (or both blank) → nothing happens.</li>
 *   <li>Only one set → startup fails, naming the missing variable.</li>
 *   <li>Invalid email or password → startup fails, naming the variable and the rule, never the value.</li>
 *   <li>Valid → {@link AdminBootstrapService#bootstrapAdmin}; an email owned by a non-admin account fails startup.</li>
 * </ul>
 *
 * An exception thrown here stops the application ({@code SpringApplication} reports it and exits).
 */
@Component
@EnableConfigurationProperties(AdminBootstrapProperties.class)
public class AdminBootstrapRunner implements ApplicationRunner {

    static final String EMAIL_VARIABLE = "ADMIN_BOOTSTRAP_EMAIL";
    static final String PASSWORD_VARIABLE = "ADMIN_BOOTSTRAP_PASSWORD";

    private static final Logger log = LoggerFactory.getLogger(AdminBootstrapRunner.class);

    private final AdminBootstrapProperties properties;
    private final AdminBootstrapService bootstrapService;
    private final Validator validator;

    public AdminBootstrapRunner(AdminBootstrapProperties properties, AdminBootstrapService bootstrapService,
            Validator validator) {
        this.properties = properties;
        this.bootstrapService = bootstrapService;
        this.validator = validator;
    }

    @Override
    public void run(ApplicationArguments args) {
        boolean email = properties.emailConfigured();
        boolean password = properties.passwordConfigured();
        if (!email && !password) {
            log.debug("Admin bootstrap: not configured");
            return;
        }
        if (!email || !password) {
            throw new IllegalStateException("Admin bootstrap is only partially configured: " + EMAIL_VARIABLE + " and "
                    + PASSWORD_VARIABLE + " must both be set, or both be left empty. Missing or blank: "
                    + (email ? PASSWORD_VARIABLE : EMAIL_VARIABLE) + ".");
        }
        String rawEmail = properties.email().strip(); // as registration does (RegisterRequest)
        requireValid("email", rawEmail, EMAIL_VARIABLE);
        requireValid("password", properties.password(), PASSWORD_VARIABLE);
        bootstrapService.bootstrapAdmin(EmailAddress.of(rawEmail), properties.password());
    }

    /** Applies the registration rules of one {@link RegisterRequest} property; the message names the rule only. */
    private void requireValid(String property, String value, String variable) {
        Set<ConstraintViolation<RegisterRequest>> violations =
                validator.validateValue(RegisterRequest.class, property, value);
        if (!violations.isEmpty()) {
            Set<String> rules = new TreeSet<>();
            violations.forEach(violation -> rules.add(violation.getMessage()));
            throw new IllegalStateException("Admin bootstrap: " + variable + " is invalid (" + String.join("; ", rules)
                    + "). It must satisfy the same rules as registration.");
        }
    }
}
