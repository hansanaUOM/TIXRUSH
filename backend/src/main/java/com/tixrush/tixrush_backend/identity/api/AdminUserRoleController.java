package com.tixrush.tixrush_backend.identity.api;

import com.tixrush.tixrush_backend.identity.application.UserRoleService;
import com.tixrush.tixrush_backend.shared.security.CurrentUser;

import jakarta.validation.Valid;

import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Organiser provisioning by administrators (T018, Q-04): {@code PATCH /api/v1/admin/users/{id}/role}.
 *
 * <p>Only {@code ROLE_ADMIN} reaches this controller: the URL rule on {@code /api/v1/admin/**} (T017) answers any other
 * role with {@code 403} and a missing/invalid token with {@code 401}. The acting administrator is {@link CurrentUser},
 * never request data; the policy lives in {@link UserRoleService}.
 *
 * <p>Responses: {@code 200} {@link UserResponse} of the target after the change; {@code 400 VALIDATION_FAILED} (role
 * not {@code CUSTOMER}/{@code ORGANISER}, missing) or {@code 400 INVALID_REQUEST} (malformed JSON, non-numeric id);
 * {@code 403 ACCESS_DENIED} (own account, or target is an administrator); {@code 404 NOT_FOUND}. The user must log in
 * again to get a token with the new role.
 */
@RestController
@RequestMapping("/api/v1/admin/users")
public class AdminUserRoleController {

    private final UserRoleService userRoleService;

    public AdminUserRoleController(UserRoleService userRoleService) {
        this.userRoleService = userRoleService;
    }

    @PatchMapping(path = "/{id}/role", consumes = MediaType.APPLICATION_JSON_VALUE,
            produces = MediaType.APPLICATION_JSON_VALUE)
    public UserResponse changeRole(@PathVariable long id, @Valid @RequestBody ChangeRoleRequest request) {
        return UserResponse.from(userRoleService.changeRole(CurrentUser.id(), id, request.toRole()));
    }
}
