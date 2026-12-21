/**
 * Shared kernel: cross-cutting technical building blocks used by every business module.
 *
 * <p>Belongs here: the UTC {@link java.time.Clock} bean and the root {@code tixrush.*} configuration properties
 * ({@code shared.config}), startup configuration checks, the API error model ({@code shared.error},
 * {@code shared.api}), correlation IDs ({@code shared.web}), the HTTP security baseline: filter chain, CORS, 401/403
 * ProblemDetails, the {@code PasswordEncoder}, the JWT signing key, encoder and decoder, the {@code role} claim →
 * {@code ROLE_*} mapping and the {@code CurrentUser} id helper ({@code shared.security}, T014/T016/T017), and later common API DTOs such as page responses and the transactional outbox infrastructure.
 * Authenticating users and deciding what goes into a token belong to {@code identity}. Does not belong here: any
 * business rule, entity or table of a specific module. The shared kernel depends on no business module; business
 * modules may depend on it.
 */
package com.tixrush.tixrush_backend.shared;
