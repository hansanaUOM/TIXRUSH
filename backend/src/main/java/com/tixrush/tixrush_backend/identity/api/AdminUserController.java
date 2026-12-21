package com.tixrush.tixrush_backend.identity.api;

import com.tixrush.tixrush_backend.identity.application.UserManagementService;
import com.tixrush.tixrush_backend.identity.domain.Role;
import com.tixrush.tixrush_backend.shared.api.PageResponse;
import com.tixrush.tixrush_backend.shared.security.CurrentUser;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Administrator user management (T019). Only {@code ROLE_ADMIN} reaches this controller (URL rule on
 * {@code /api/v1/admin/**}, T017): other roles get {@code 403}, a missing/invalid token {@code 401}. The acting
 * administrator is {@link CurrentUser}; the policy lives in {@link UserManagementService}. Role changes are in
 * {@link AdminUserRoleController} (T018).
 *
 * <ul>
 *   <li>{@code GET /api/v1/admin/users?page&size&query&role} → {@code 200} {@link PageResponse} of {@link UserResponse}.
 *       {@code page} ≥ 0 (default 0), {@code size} 1–{@value PageResponse#MAX_SIZE} (default
 *       {@value PageResponse#DEFAULT_SIZE}), {@code query} ≤ {@value #MAX_QUERY_LENGTH} characters, {@code role}
 *       exactly {@code CUSTOMER}, {@code ORGANISER} or {@code ADMIN} (empty = all roles); otherwise
 *       {@code 400 VALIDATION_FAILED} (non-numeric page/size: {@code 400 INVALID_REQUEST}).</li>
 *   <li>{@code POST /api/v1/admin/users/{id}/suspend} and {@code /reactivate} (no body) → {@code 200}
 *       {@link UserResponse}; {@code 403 ACCESS_DENIED} for the caller's own account (and, for suspension, another
 *       administrator); {@code 404 NOT_FOUND}.</li>
 * </ul>
 */
@RestController
@RequestMapping(path = "/api/v1/admin/users", produces = MediaType.APPLICATION_JSON_VALUE)
public class AdminUserController {

    static final int MAX_QUERY_LENGTH = 254; // longest possible email; longer than any display name (100)
    static final String ROLE_PATTERN = "(CUSTOMER|ORGANISER|ADMIN)?"; // empty = no filter

    private final UserManagementService userManagementService;

    public AdminUserController(UserManagementService userManagementService) {
        this.userManagementService = userManagementService;
    }

    @GetMapping
    public PageResponse<UserResponse> listUsers(
            @RequestParam(name = "page", defaultValue = "0") @Min(0) int page,
            @RequestParam(name = "size", defaultValue = "" + PageResponse.DEFAULT_SIZE)
            @Min(1) @Max(PageResponse.MAX_SIZE) int size,
            @RequestParam(name = "query", required = false)
            @Size(max = MAX_QUERY_LENGTH) String query,
            @RequestParam(name = "role", required = false)
            @Pattern(regexp = ROLE_PATTERN, message = "must be CUSTOMER, ORGANISER or ADMIN") String role) {
        Role roleFilter = role == null || role.isEmpty() ? null : Role.valueOf(role);
        return PageResponse.from(userManagementService.listUsers(query, roleFilter, page, size), UserResponse::from);
    }

    @PostMapping("/{id}/suspend")
    public UserResponse suspend(@PathVariable long id) {
        return UserResponse.from(userManagementService.suspend(CurrentUser.id(), id));
    }

    @PostMapping("/{id}/reactivate")
    public UserResponse reactivate(@PathVariable long id) {
        return UserResponse.from(userManagementService.reactivate(CurrentUser.id(), id));
    }
}
