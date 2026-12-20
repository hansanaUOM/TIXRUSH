package com.tixrush.tixrush_backend.identity.application;

import com.tixrush.tixrush_backend.identity.infrastructure.UserRepository;
import com.tixrush.tixrush_backend.shared.error.NotFoundException;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Reads a user's own account profile (FR-04 read part, T017). The id comes from the verified access token
 * ({@code shared.security.CurrentUser}), never from the request.
 *
 * <p>If the account no longer exists although its token is still valid (tokens live up to their TTL), the caller gets
 * the standard {@code 404 NOT_FOUND} ProblemDetail rather than an internal error.
 */
@Service
public class UserProfileService {

    static final String USER_NOT_FOUND_DETAIL = "The user account was not found.";

    private final UserRepository userRepository;

    public UserProfileService(UserRepository userRepository) {
        this.userRepository = userRepository;
    }

    /**
     * @param userId id of the authenticated user
     * @return the account's safe, public facts (no password hash)
     * @throws NotFoundException if no account has this id
     */
    @Transactional(readOnly = true)
    public RegisteredUser getProfile(long userId) {
        return userRepository.findById(userId)
                .map(RegisteredUser::from)
                .orElseThrow(() -> new NotFoundException(USER_NOT_FOUND_DETAIL));
    }
}
