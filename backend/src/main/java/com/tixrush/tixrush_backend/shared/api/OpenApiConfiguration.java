package com.tixrush.tixrush_backend.shared.api;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import com.tixrush.tixrush_backend.shared.security.SecurityConfiguration;

import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.Operation;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.security.SecurityRequirement;
import io.swagger.v3.oas.models.security.SecurityScheme;

import org.springdoc.core.customizers.OpenApiCustomizer;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.server.PathContainer;
import org.springframework.web.util.pattern.PathPattern;
import org.springframework.web.util.pattern.PathPatternParser;

/**
 * Metadata and authentication scheme of the generated OpenAPI document (T020, springdoc-openapi). Only active when the
 * documentation is enabled ({@code springdoc.api-docs.enabled=true}, i.e. the {@code api-docs} profile); it describes
 * the existing endpoints and adds none.
 *
 * <ul>
 *   <li>One HTTP bearer scheme, {@value #BEARER_SCHEME} ({@code bearerFormat: JWT}): the access token from
 *       {@code POST /api/v1/auth/login}. It is the document's default requirement, so Swagger UI's "Authorize" token is
 *       sent as {@code Authorization: Bearer <token>} on protected operations. No secret is part of the document.</li>
 *   <li>Operations that {@link SecurityConfiguration} makes public (registration/login, {@code GET} catalogue) get an
 *       empty security requirement ("no authentication"), taken from the same path constants as the filter chain.</li>
 * </ul>
 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(name = "springdoc.api-docs.enabled", havingValue = "true")
public class OpenApiConfiguration {

    public static final String BEARER_SCHEME = "bearerAuth";

    static final String TITLE = "TixRush API";
    static final String VERSION = "v1";
    static final String DESCRIPTION = """
            REST API of TixRush, a high-demand ticketing and flash-sale reservation platform: account registration \
            and login, user and role administration, and (in later versions) events, flash sales, reservations, \
            checkout and orders. All paths are under /api/v1; errors are RFC 9457 problem details with a \
            machine-readable `code` and a `correlationId`.

            **Authentication:** call `POST /api/v1/auth/login`, then use **Authorize** and paste the `accessToken` \
            (without the word Bearer). Tokens expire after 60 minutes; roles come from the account at login time.""";

    private static final List<PathPattern> PUBLIC_ANY_METHOD =
            List.of(PathPatternParser.defaultInstance.parse(SecurityConfiguration.TOKENLESS_PATHS));

    private static final List<PathPattern> PUBLIC_GET = parse(SecurityConfiguration.PUBLIC_CATALOGUE_GET_PATHS);

    @Bean
    OpenAPI tixrushOpenApi() {
        return new OpenAPI()
                .info(new Info().title(TITLE).version(VERSION).description(DESCRIPTION))
                .components(new Components().addSecuritySchemes(BEARER_SCHEME, new SecurityScheme()
                        .type(SecurityScheme.Type.HTTP)
                        .scheme("bearer")
                        .bearerFormat("JWT")
                        .description("Access token from POST /api/v1/auth/login, sent as "
                                + "`Authorization: Bearer <token>`.")))
                .addSecurityItem(new SecurityRequirement().addList(BEARER_SCHEME));
    }

    /** Marks the operations that need no token, so Swagger UI shows them without a lock and sends no header. */
    @Bean
    OpenApiCustomizer publicOperationsCustomizer() {
        return openApi -> {
            if (openApi.getPaths() == null) {
                return;
            }
            openApi.getPaths().forEach((path, item) -> {
                PathContainer container = PathContainer.parsePath(path);
                if (matches(PUBLIC_ANY_METHOD, container)) {
                    item.readOperations().forEach(OpenApiConfiguration::markPublic);
                } else if (matches(PUBLIC_GET, container) && item.getGet() != null) {
                    markPublic(item.getGet());
                }
            });
        };
    }

    private static void markPublic(Operation operation) {
        operation.setSecurity(new ArrayList<>()); // an empty list overrides the global bearer requirement
    }

    private static boolean matches(List<PathPattern> patterns, PathContainer path) {
        return patterns.stream().anyMatch(pattern -> pattern.matches(path));
    }

    private static List<PathPattern> parse(String[] patterns) {
        return Arrays.stream(patterns).map(PathPatternParser.defaultInstance::parse).toList();
    }
}
