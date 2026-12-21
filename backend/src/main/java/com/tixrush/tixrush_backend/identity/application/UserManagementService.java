package com.tixrush.tixrush_backend.identity.application;

import java.time.Clock;
import java.time.Instant;

import com.tixrush.tixrush_backend.identity.domain.Role;
import com.tixrush.tixrush_backend.identity.domain.User;
import com.tixrush.tixrush_backend.identity.infrastructure.UserRepository;
import com.tixrush.tixrush_backend.shared.error.BusinessException;
import com.tixrush.tixrush_backend.shared.error.ErrorCode;
import com.tixrush.tixrush_backend.shared.error.NotFoundException;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Administrator user management (T019, SRS §2.2): list, suspend and reactivate accounts. Callers are already
 * authorised as {@code ADMIN} by the URL rule on {@code /api/v1/admin/**}; this class enforces the account policy:
 *
 * <ul>
 *   <li><b>Own account:</b> an administrator can neither suspend nor reactivate their own account →
 *       {@code 403 ACCESS_DENIED} (a suspended admin's still-valid token must not undo its own suspension).</li>
 *   <li><b>Other administrators cannot be suspended</b> → {@code 403 ACCESS_DENIED}, like role changes (T018): admin
 *       accounts are managed only through the bootstrap. Otherwise two admins could suspend each other with their
 *       still-valid tokens and lock the platform out. Reactivating an admin (suspended outside the API) is allowed.</li>
 *   <li><b>Idempotent:</b> suspending a suspended account or reactivating an active one succeeds without changing
 *       anything (not even {@code updatedAt}).</li>
 *   <li>Only the status (and {@code updatedAt}) changes; role, email, password and name are kept. Nothing is deleted.</li>
 *   <li>Unknown id → {@code 404 NOT_FOUND}.</li>
 * </ul>
 *
 * Status changes do not revoke issued tokens: a suspended user cannot log in again (T016), but tokens issued before the
 * suspension stay valid until they expire (at most the token TTL, 60 minutes by default).
 */
@Service
public class UserManagementService {

    static final String SELF_STATUS_CHANGE_DETAIL = "Administrators cannot change the status of their own account.";
    static final String ADMIN_SUSPENSION_DETAIL = "Administrator accounts cannot be suspended.";

    private static final Logger log = LoggerFactory.getLogger(UserManagementService.class);

    private final UserRepository userRepository;
    private final Clock clock;

    public UserManagementService(UserRepository userRepository, Clock clock) {
        this.userRepository = userRepository;
        this.clock = clock;
    }

    /**
     * Lists accounts, filtered and paginated by the database, ordered by id.
     *
     * @param query free text matched as a substring of email or display name (see {@link #likePattern}); null or
     *              blank = no search
     * @param role  only accounts with this role; null = all roles
     * @param page  0-based page number (validated by the caller)
     * @param size  page size (validated by the caller)
     */
    @Transactional(readOnly = true)
    public Page<RegisteredUser> listUsers(String query, Role role, int page, int size) {
        return userRepository.search(role == null ? null : role.name(), likePattern(query), PageRequest.of(page, size))
                .map(RegisteredUser::from);
    }

    /** Suspends another non-admin account; idempotent. */
    @Transactional
    public RegisteredUser suspend(long actingAdminId, long targetUserId) {
        User target = lockTarget(actingAdminId, targetUserId);
        if (target.getRole() == Role.ADMIN) {
            throw new BusinessException(ErrorCode.ACCESS_DENIED, ADMIN_SUSPENSION_DETAIL);
        }
        if (target.suspend(Instant.now(clock))) {
            log.info("User id={} suspended by administrator id={}", targetUserId, actingAdminId);
        }
        return RegisteredUser.from(target);
    }

    /** Reactivates another account; idempotent. */
    @Transactional
    public RegisteredUser reactivate(long actingAdminId, long targetUserId) {
        User target = lockTarget(actingAdminId, targetUserId);
        if (target.reactivate(Instant.now(clock))) {
            log.info("User id={} reactivated by administrator id={}", targetUserId, actingAdminId);
        }
        return RegisteredUser.from(target);
    }

    private User lockTarget(long actingAdminId, long targetUserId) {
        if (actingAdminId == targetUserId) {
            throw new BusinessException(ErrorCode.ACCESS_DENIED, SELF_STATUS_CHANGE_DETAIL);
        }
        return userRepository.findByIdForUpdate(targetUserId)
                .orElseThrow(() -> new NotFoundException(UserProfileService.USER_NOT_FOUND_DETAIL));
    }

    /**
     * Search semantics: the query is stripped; blank means "no search". Otherwise it must appear as a contiguous
     * substring of the email or the display name. {@code %}, {@code _} and the escape character are matched
     * literally (escaped with {@link UserRepository#LIKE_ESCAPE}). Case and accent handling follow the columns'
     * collations (see {@link UserRepository#search}).
     */
    static String likePattern(String query) {
        if (query == null || query.isBlank()) {
            return null;
        }
        String escape = String.valueOf(UserRepository.LIKE_ESCAPE);
        String literal = query.strip()
                .replace(escape, escape + escape)
                .replace("%", escape + "%")
                .replace("_", escape + "_");
        return "%" + literal + "%";
    }
}
