/**
 * Shared kernel: cross-cutting technical building blocks used by every business module.
 *
 * <p>Belongs here: the UTC {@link java.time.Clock} bean and the root {@code tixrush.*} configuration properties
 * ({@code shared.config}), startup configuration checks, and later the API error model, correlation IDs, common API
 * DTOs such as page responses, and the transactional outbox infrastructure. Does not belong here: any business rule,
 * entity or table of a specific module. The shared kernel depends on no business module; business modules may depend
 * on it.
 */
package com.tixrush.tixrush_backend.shared;
