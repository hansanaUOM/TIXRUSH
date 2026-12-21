package com.tixrush.tixrush_backend.identity.application;

import java.time.Clock;
import java.time.Instant;

import com.tixrush.tixrush_backend.identity.domain.EmailAddress;
import com.tixrush.tixrush_backend.identity.domain.Role;
import com.tixrush.tixrush_backend.identity.domain.User;
import com.tixrush.tixrush_backend.identity.infrastructure.UserConstraintViolations;
import com.tixrush.tixrush_backend.identity.infrastructure.UserRepository;
import com.tixrush.tixrush_backend.shared.error.ConflictException;
import com.tixrush.tixrush_backend.shared.error.ErrorCode;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Customer self-registration (FR-01, T015).
 *
 * <ul>
 *   <li>The role is always {@link Role#CUSTOMER}: this use case has no role parameter, so no caller input can choose
 *       another role. Organisers and administrators are created by other flows (T018).</li>
 *   <li>The password is encoded with the application's {@link PasswordEncoder} ({@code {bcrypt}...}); the raw value
 *       is never stored, returned or logged. Callers validate length first (BCrypt accepts at most 72 UTF-8 bytes).</li>
 *   <li><b>Duplicate emails are detected only by the database</b> ({@code uk_users_email}, case-insensitive on the
 *       normalised address). There is deliberately no "does it exist?" pre-check: two concurrent requests could both
 *       pass it. The insert is flushed inside this short transaction, and exactly that constraint's violation becomes
 *       {@code 409 EMAIL_ALREADY_REGISTERED}. Any other integrity failure is rethrown unchanged, so the global handler
 *       reports it as a generic 500 instead of a misleading "already registered".</li>
 * </ul>
 */
@Service
public class UserRegistrationService {

    static final String EMAIL_ALREADY_REGISTERED_DETAIL = "An account with this email address already exists.";

    private static final Logger log = LoggerFactory.getLogger(UserRegistrationService.class);

    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;
    private final Clock clock;

    public UserRegistrationService(UserRepository userRepository, PasswordEncoder passwordEncoder, Clock clock) {
        this.userRepository = userRepository;
        this.passwordEncoder = passwordEncoder;
        this.clock = clock;
    }

    /**
     * Registers a new, active customer account.
     *
     * @param rawEmail    email as entered; normalised with {@link EmailAddress#of(String)}
     * @param rawPassword validated password (8+ characters, at most 72 UTF-8 bytes)
     * @param displayName validated, non-blank display name
     * @throws ConflictException {@code EMAIL_ALREADY_REGISTERED} if an account with the same normalised email exists
     */
    @Transactional
    public RegisteredUser registerCustomer(String rawEmail, String rawPassword, String displayName) {
        EmailAddress email = EmailAddress.of(rawEmail);
        String passwordHash = passwordEncoder.encode(rawPassword);
        User user = new User(email, passwordHash, displayName, Role.CUSTOMER, Instant.now(clock));
        try {
            User saved = userRepository.saveAndFlush(user);
            log.info("Registered customer account id={}", saved.getId());
            return RegisteredUser.from(saved);
        } catch (DataIntegrityViolationException ex) {
            if (UserConstraintViolations.isDuplicateEmail(ex)) {
                log.debug("Registration rejected: email already registered");
                throw new ConflictException(ErrorCode.EMAIL_ALREADY_REGISTERED, EMAIL_ALREADY_REGISTERED_DETAIL);
            }
            throw ex;
        }
    }
}
