package com.tixrush.tixrush_backend.identity.api;

import com.tixrush.tixrush_backend.identity.application.UserRegistrationService;

import jakarta.validation.Valid;

import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * Customer self-registration (FR-01, T015). Public: {@code /api/v1/auth/**} is permitted by the security baseline
 * (T014). Only HTTP mapping and validation here; the use case is {@link UserRegistrationService}.
 *
 * <p>Responses: {@code 201} with {@link UserResponse}; {@code 400 VALIDATION_FAILED} (with {@code errors[]}) for invalid
 * input; {@code 400 INVALID_REQUEST} for malformed JSON; {@code 409 EMAIL_ALREADY_REGISTERED}; all errors as
 * ProblemDetails via {@code GlobalExceptionHandler}.
 */
@RestController
@RequestMapping("/api/v1/auth")
public class RegistrationController {

    private final UserRegistrationService registrationService;

    public RegistrationController(UserRegistrationService registrationService) {
        this.registrationService = registrationService;
    }

    @PostMapping(path = "/register", consumes = MediaType.APPLICATION_JSON_VALUE,
            produces = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    public UserResponse register(@Valid @RequestBody RegisterRequest request) {
        return UserResponse.from(registrationService.registerCustomer(
                request.email(), request.password(), request.displayName()));
    }
}
