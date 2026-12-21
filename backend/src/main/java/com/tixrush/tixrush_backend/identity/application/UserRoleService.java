package com.tixrush.tixrush_backend.identity.application;

import java.time.Clock;
import java.time.Instant;
import java.util.Set;

import com.tixrush.tixrush_backend.identity.domain.Role;
import com.tixrush.tixrush_backend.identity.domain.User;
import com.tixrush.tixrush_backend.identity.infrastructure.UserRepository;
import com.tixrush.tixrush_backend.shared.error.BusinessException;
import com.tixrush.tixrush_backend.shared.error.ErrorCode;
import com.tixrush.tixrush_backend.shared.error.NotFoundException;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Administrator-controlled role changes (T018, Q-04): organisers are existing customer accounts promoted by an
 * administrator; there is no organiser self-registration. Callers are already authorised as {@code ADMIN} by the URL
 * rule on {@code /api/v1/admin/**}; this class enforces the role <em>policy</em>:
 *
 * <ul>
 *   <li>Only {@link #ASSIGNABLE_ROLES} ({@code CUSTOMER}, {@code ORGANISER}) can be assigned. {@code ADMIN} cannot:
 *       the first admin comes from the configuration bootstrap ({@link AdminBootstrapService}) only.</li>
 *   <li>An administrator cannot change their own role (that would remove their {@code ADMIN} role and could lock the
 *       platform out of administration) → {@code 403 ACCESS_DENIED}.</li>
 *   <li>The role of another {@code ADMIN} account cannot be changed either → {@code 403 ACCESS_DENIED}. Since admins
 *       cannot be created through the API, demoting one could not be undone through it.</li>
 *   <li>Unknown target → {@code 404 NOT_FOUND}.</li>
 * </ul>
 *
 * Only the role (and {@code updatedAt}) changes. Already issued tokens keep the role they were issued with until they
 * expire; the user gets the new role in the token of their next login.
 */
@Service
public class UserRoleService {

    /** Roles an administrator may assign through the API. */
    public static final Set<Role> ASSIGNABLE_ROLES = Set.of(Role.CUSTOMER, Role.ORGANISER);

    static final String ROLE_NOT_ASSIGNABLE_DETAIL = "The ADMIN role cannot be assigned.";
    static final String SELF_CHANGE_DETAIL = "Administrators cannot change their own role.";
    static final String ADMIN_TARGET_DETAIL = "The role of an administrator account cannot be changed.";

    private static final Logger log = LoggerFactory.getLogger(UserRoleService.class);

    private final UserRepository userRepository;
    private final Clock clock;

    public UserRoleService(UserRepository userRepository, Clock clock) {
        this.userRepository = userRepository;
        this.clock = clock;
    }

    /**
     * @param actingAdminId id of the authenticated administrator ({@code CurrentUser.id()})
     * @param targetUserId  id of the account to change
     * @param newRole       {@code CUSTOMER} or {@code ORGANISER}
     * @return the target account's safe facts after the change
     * @throws BusinessException {@code ACCESS_DENIED} for a non-assignable role, the caller's own account or another
     *                           administrator; {@code NOT_FOUND} if the target does not exist
     */
    @Transactional
    public RegisteredUser changeRole(long actingAdminId, long targetUserId, Role newRole) {
        if (!ASSIGNABLE_ROLES.contains(newRole)) {
            throw new BusinessException(ErrorCode.ACCESS_DENIED, ROLE_NOT_ASSIGNABLE_DETAIL);
        }
        if (actingAdminId == targetUserId) {
            throw new BusinessException(ErrorCode.ACCESS_DENIED, SELF_CHANGE_DETAIL);
        }
        // Row lock: a concurrent suspension (T019) of the same user must not be overwritten by this update.
        User target = userRepository.findByIdForUpdate(targetUserId)
                .orElseThrow(() -> new NotFoundException(UserProfileService.USER_NOT_FOUND_DETAIL));
        if (target.getRole() == Role.ADMIN) {
            throw new BusinessException(ErrorCode.ACCESS_DENIED, ADMIN_TARGET_DETAIL);
        }
        Role previous = target.getRole();
        if (target.changeRole(newRole, Instant.now(clock))) {
            log.info("Role of user id={} changed from {} to {} by administrator id={}", targetUserId, previous,
                    newRole, actingAdminId);
        }
        return RegisteredUser.from(target);
    }
}
