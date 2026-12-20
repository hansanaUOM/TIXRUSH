package com.tixrush.tixrush_backend.identity.api;

import com.tixrush.tixrush_backend.identity.domain.Role;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;

/**
 * Body of {@code PATCH /api/v1/admin/users/{id}/role}: {@code {"role": "ORGANISER"}}.
 *
 * <p>Only {@code role} exists; anything else in the JSON (email, password, status, ...) is not bound and changes
 * nothing. The value must be exactly {@code CUSTOMER} or {@code ORGANISER} ({@code UserRoleService.ASSIGNABLE_ROLES});
 * {@code ADMIN}, other names and other spellings get {@code 400 VALIDATION_FAILED}. It is a {@code String} rather than
 * {@link Role} so that unknown values produce that validation response instead of a JSON parse error.
 *
 * @param role the role to assign
 */
public record ChangeRoleRequest(
        @NotBlank @Pattern(regexp = ASSIGNABLE_ROLE_PATTERN, message = ASSIGNABLE_ROLE_MESSAGE) String role) {

    static final String ASSIGNABLE_ROLE_PATTERN = "CUSTOMER|ORGANISER";
    static final String ASSIGNABLE_ROLE_MESSAGE = "must be CUSTOMER or ORGANISER";

    Role toRole() {
        return Role.valueOf(role);
    }
}
