package com.tixrush.tixrush_backend.identity.application;

import java.nio.charset.StandardCharsets;
import java.util.Optional;
import java.util.UUID;

import com.tixrush.tixrush_backend.identity.application.AccessTokenIssuer.IssuedAccessToken;
import com.tixrush.tixrush_backend.identity.domain.EmailAddress;
import com.tixrush.tixrush_backend.identity.domain.User;
import com.tixrush.tixrush_backend.identity.domain.UserStatus;
import com.tixrush.tixrush_backend.identity.infrastructure.UserRepository;
import com.tixrush.tixrush_backend.shared.error.BusinessException;
import com.tixrush.tixrush_backend.shared.error.ErrorCode;
import com.tixrush.tixrush_backend.shared.security.PasswordEncoderConfiguration;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

/**
 * Login with email and password, issuing an access token (FR-02, T016).
 *
 * <ol>
 *   <li>Normalise the email ({@link EmailAddress#of(String)}) and look the user up.</li>
 *   <li>Verify the password with the application's {@link PasswordEncoder}.</li>
 *   <li>Only then check the status: a suspended account with the <em>correct</em> password gets
 *       {@code 403 ACCOUNT_SUSPENDED}; with a wrong password it gets the normal {@code 401}, so suspension is not
 *       revealed to someone who does not know the password.</li>
 *   <li>Issue a token carrying the role <em>stored in the database</em>; nothing in the request can affect it.</li>
 * </ol>
 *
 * <p><b>No account enumeration:</b> an unknown email, a malformed email, a wrong password, and a password that cannot
 * possibly match (over BCrypt's 72-byte limit) all produce the same {@code 401 INVALID_CREDENTIALS} with the same
 * message. For an unknown email a BCrypt comparison against a dummy hash is still performed, so the response time does
 * not reveal whether the email exists.
 *
 * <p>Not {@code @Transactional}: the only database access is one lookup (its own short read), and the deliberately
 * slow BCrypt check must not hold a database connection. Passwords, hashes and tokens are never logged; log lines name
 * only the user id where one is known.
 */
@Service
public class LoginService {

    static final String INVALID_CREDENTIALS_DETAIL = "Invalid email or password.";
    static final String ACCOUNT_SUSPENDED_DETAIL = "This account is suspended.";

    private static final Logger log = LoggerFactory.getLogger(LoginService.class);

    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;
    private final AccessTokenIssuer accessTokenIssuer;
    /** A valid hash of a random value, compared against when there is no user, to equalise timing. */
    private final String dummyHash;
    private final String dummyPassword = UUID.randomUUID().toString();

    public LoginService(UserRepository userRepository, PasswordEncoder passwordEncoder,
            AccessTokenIssuer accessTokenIssuer) {
        this.userRepository = userRepository;
        this.passwordEncoder = passwordEncoder;
        this.accessTokenIssuer = accessTokenIssuer;
        this.dummyHash = passwordEncoder.encode(UUID.randomUUID().toString());
    }

    /**
     * @throws BusinessException {@code INVALID_CREDENTIALS} (401) or {@code ACCOUNT_SUSPENDED} (403)
     */
    public IssuedAccessToken login(String rawEmail, String rawPassword) {
        Optional<User> found = findUser(rawEmail);
        boolean passwordMatches = found.isPresent() && passwordMatches(rawPassword, found.get().getPasswordHash());
        if (found.isEmpty()) {
            passwordEncoder.matches(dummyPassword, dummyHash); // same BCrypt work as for an existing account
        }
        if (!passwordMatches) {
            log.info("Login failed: invalid credentials");
            throw new BusinessException(ErrorCode.INVALID_CREDENTIALS, INVALID_CREDENTIALS_DETAIL);
        }
        User user = found.get();
        if (user.getStatus() != UserStatus.ACTIVE) {
            log.info("Login rejected: account suspended, user id={}", user.getId());
            throw new BusinessException(ErrorCode.ACCOUNT_SUSPENDED, ACCOUNT_SUSPENDED_DETAIL);
        }
        IssuedAccessToken token = accessTokenIssuer.issueFor(user);
        log.info("Login succeeded, user id={}", user.getId());
        return token;
    }

    private Optional<User> findUser(String rawEmail) {
        EmailAddress email;
        try {
            email = EmailAddress.of(rawEmail);
        } catch (IllegalArgumentException ex) {
            return Optional.empty(); // cannot belong to any account (blank or longer than any stored address)
        }
        return userRepository.findByEmail(email);
    }

    /** False, without calling BCrypt's matcher, for input BCrypt rejects; it can never be a stored password. */
    private boolean passwordMatches(String rawPassword, String passwordHash) {
        if (rawPassword == null
                || rawPassword.getBytes(StandardCharsets.UTF_8).length > PasswordEncoderConfiguration.MAX_PASSWORD_BYTES) {
            passwordEncoder.matches(dummyPassword, dummyHash);
            return false;
        }
        return passwordEncoder.matches(rawPassword, passwordHash);
    }
}
