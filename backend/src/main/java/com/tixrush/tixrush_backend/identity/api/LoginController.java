package com.tixrush.tixrush_backend.identity.api;

import com.tixrush.tixrush_backend.identity.application.LoginService;

import jakarta.validation.Valid;

import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Login (FR-02, T016). Public ({@code /api/v1/auth/**}); bearer tokens are ignored on this path. Only HTTP mapping and
 * presence validation here; the use case is {@link LoginService}.
 *
 * <p>Responses: {@code 200} {@link LoginResponse}; {@code 400 VALIDATION_FAILED} (missing/blank fields);
 * {@code 401 INVALID_CREDENTIALS} (identical for unknown email and wrong password); {@code 403 ACCOUNT_SUSPENDED}.
 * Spring Security adds {@code Cache-Control: no-store}, so the token is not cached.
 */
@RestController
@RequestMapping("/api/v1/auth")
public class LoginController {

    private final LoginService loginService;

    public LoginController(LoginService loginService) {
        this.loginService = loginService;
    }

    @PostMapping(path = "/login", consumes = MediaType.APPLICATION_JSON_VALUE,
            produces = MediaType.APPLICATION_JSON_VALUE)
    public LoginResponse login(@Valid @RequestBody LoginRequest request) {
        return LoginResponse.from(loginService.login(request.email(), request.password()));
    }
}
