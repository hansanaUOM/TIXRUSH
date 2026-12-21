package com.tixrush.tixrush_backend.identity.api;

import com.tixrush.tixrush_backend.identity.application.UserProfileService;
import com.tixrush.tixrush_backend.shared.security.CurrentUser;

import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * The caller's own account (T017). Requires authentication (any role; {@code SecurityConfiguration}). The user is the
 * verified token's {@code sub} via {@link CurrentUser}; the endpoint has no id parameter, so a client cannot ask for
 * another user's profile.
 *
 * <p>Responses: {@code 200} with {@link UserResponse} (no password hash); {@code 401 UNAUTHENTICATED} without a valid
 * token; {@code 404 NOT_FOUND} if the account no longer exists. Errors are ProblemDetails.
 */
@RestController
@RequestMapping("/api/v1/users")
public class CurrentUserController {

    private final UserProfileService userProfileService;

    public CurrentUserController(UserProfileService userProfileService) {
        this.userProfileService = userProfileService;
    }

    @GetMapping(path = "/me", produces = MediaType.APPLICATION_JSON_VALUE)
    public UserResponse me() {
        return UserResponse.from(userProfileService.getProfile(CurrentUser.id()));
    }
}
