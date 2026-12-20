package com.tixrush.tixrush_backend.identity.application;

import java.time.Clock;
import java.time.Instant;
import java.util.Optional;

import com.tixrush.tixrush_backend.identity.domain.EmailAddress;
import com.tixrush.tixrush_backend.identity.domain.Role;
import com.tixrush.tixrush_backend.identity.domain.User;
import com.tixrush.tixrush_backend.identity.infrastructure.UserConstraintViolations;
import com.tixrush.tixrush_backend.identity.infrastructure.UserRepository;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

/**
 * Creates the first administrator account from configuration (T018). The only way an {@code ADMIN} account comes into
 * existence: no API assigns the role ({@link UserRoleService}).
 *
 * <ol>
 *   <li>If any {@code ADMIN} account exists → nothing is done; existing accounts are never modified (no email,
 *       password, role or status change), so later startups with the same, changed or removed settings are no-ops.</li>
 *   <li>Otherwise a new {@code ADMIN}/{@code ACTIVE} account is inserted (one short transaction: the repository's
 *       {@code saveAndFlush}) with the BCrypt hash of the configured password. Hashing happens before, outside any
 *       transaction.</li>
 *   <li>If the insert hits {@code uk_users_email}, the account with that email decides: an {@code ADMIN} means another
 *       instance bootstrapped concurrently with the same settings → treated as done; any other role → startup error.
 *       Bootstrap never promotes an existing account and never overwrites its password.</li>
 * </ol>
 *
 * <p><b>Concurrency, honestly:</b> the "admin exists?" check and the insert are not atomic. Instances started at the
 * same moment with the <em>same</em> email cannot create two accounts (the unique email key admits one; the other
 * sees an {@code ADMIN} and stops). Instances started at the same moment with <em>different</em> bootstrap emails
 * could each create an admin: the schema has no "at most one admin" constraint, and v1 runs a single backend
 * instance, so none was added. Arguments are validated by the caller ({@code identity.api.AdminBootstrapRunner});
 * passwords and hashes are never logged or put in exception messages.
 */
@Service
public class AdminBootstrapService {

    static final String DISPLAY_NAME = "Administrator";

    static final String EMAIL_TAKEN_MESSAGE = "Admin bootstrap failed: the email configured in ADMIN_BOOTSTRAP_EMAIL "
            + "already belongs to an existing non-admin account. Bootstrap never promotes or changes existing accounts. "
            + "Configure an email that is not registered yet, or remove ADMIN_BOOTSTRAP_EMAIL and "
            + "ADMIN_BOOTSTRAP_PASSWORD.";

    private static final Logger log = LoggerFactory.getLogger(AdminBootstrapService.class);

    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;
    private final Clock clock;

    public AdminBootstrapService(UserRepository userRepository, PasswordEncoder passwordEncoder, Clock clock) {
        this.userRepository = userRepository;
        this.passwordEncoder = passwordEncoder;
        this.clock = clock;
    }

    /** What a bootstrap run did. */
    public enum Outcome {
        /** A new administrator account was created. */
        CREATED,
        /** An administrator already existed; nothing was changed. */
        ADMIN_ALREADY_EXISTS
    }

    /**
     * @param email       validated, normalised email address
     * @param rawPassword validated password (8+ characters, at most 72 UTF-8 bytes); never stored or logged
     * @throws IllegalStateException if the email belongs to an existing non-admin account (message has no values)
     */
    public Outcome bootstrapAdmin(EmailAddress email, String rawPassword) {
        if (userRepository.existsByRole(Role.ADMIN)) {
            log.info("Admin bootstrap: an administrator account already exists; nothing changed");
            return Outcome.ADMIN_ALREADY_EXISTS;
        }
        String passwordHash = passwordEncoder.encode(rawPassword);
        User admin = new User(email, passwordHash, DISPLAY_NAME, Role.ADMIN, Instant.now(clock));
        try {
            User saved = userRepository.saveAndFlush(admin);
            log.info("Admin bootstrap: created administrator account id={}, email={}", saved.getId(), email);
            return Outcome.CREATED;
        } catch (DataIntegrityViolationException ex) {
            if (!UserConstraintViolations.isDuplicateEmail(ex)) {
                throw ex;
            }
            Optional<User> existing = userRepository.findByEmail(email);
            if (existing.isPresent() && existing.get().getRole() == Role.ADMIN) {
                log.info("Admin bootstrap: administrator account id={} was created concurrently; nothing changed",
                        existing.get().getId());
                return Outcome.ADMIN_ALREADY_EXISTS;
            }
            throw new IllegalStateException(EMAIL_TAKEN_MESSAGE);
        }
    }
}
