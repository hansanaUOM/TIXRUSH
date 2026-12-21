package com.tixrush.tixrush_backend.shared.security;

import java.time.Duration;
import java.util.List;

import jakarta.servlet.DispatcherType;

import com.tixrush.tixrush_backend.shared.web.CorrelationIdFilter;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.security.oauth2.server.resource.web.BearerTokenResolver;
import org.springframework.security.oauth2.server.resource.web.DefaultBearerTokenResolver;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.util.matcher.RequestMatcher;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;
import org.springframework.web.servlet.HandlerExceptionResolver;

/**
 * Secure-by-default HTTP security baseline (T014): one stateless {@link SecurityFilterChain} for the whole backend.
 *
 * <ul>
 *   <li><b>Stateless:</b> no HTTP session is created or used, and no request cache. Every request must carry its own
 *       credentials.</li>
 *   <li><b>Bearer JWT authentication</b> (T016, OAuth2 Resource Server): an {@code Authorization: Bearer <token>}
 *       header is verified by the {@link JwtConfiguration} decoder (HS256 signature, {@code exp}, {@code sub}). A valid
 *       token authenticates the request as principal {@code sub} (the user id). Missing, malformed, expired or wrongly
 *       signed tokens get the same 401 ProblemDetail as any unauthenticated request. Tokens are read only from the
 *       header (never from query parameters or form bodies) and are <b>ignored on {@code /api/v1/auth/**}</b>, so a
 *       stale token cannot block registration or login.</li>
 *   <li><b>Roles</b> (T017): the token's {@code role} claim becomes one {@code ROLE_*} authority through
 *       {@link JwtRoleAuthoritiesConverter} (allow-list; unknown or missing → none), next to Spring Security 7's
 *       {@code FACTOR_BEARER}. The principal name is the {@code sub} claim; {@link CurrentUser} reads it as the user
 *       id.</li>
 *   <li><b>CSRF disabled</b> on purpose: CSRF attacks abuse credentials that the browser attaches automatically
 *       (session cookies, HTTP Basic). This API authenticates only with an explicit {@code Authorization: Bearer}
 *       header, which a cross-site page cannot make the browser send, and it creates no session cookie. If the API
 *       ever accepts cookie authentication directly, CSRF protection must be re-enabled for it. (The frontend's
 *       cookie, decision D-07, belongs to the Next.js server, which then calls this API with a bearer header.)</li>
 *   <li><b>No login mechanism of Spring's own:</b> form login, HTTP Basic and logout are disabled, and Boot's
 *       generated in-memory user is excluded ({@code spring.autoconfigure.exclude} in {@code application.properties}),
 *       so no default password exists or is logged.</li>
 *   <li><b>Public:</b> {@code GET /actuator/health}; everything under {@code /api/v1/auth/**} (registration and login,
 *       T015/T016); {@code GET} (only) on the public catalogue paths {@code /api/v1/events[/**]} and
 *       {@code /api/v1/flash-sales[/**]}; and error dispatches, so an error raised while handling an already
 *       authorised request is rendered rather than turned into a 401.</li>
 *   <li><b>Role rules</b> (T017, plan §5.1): {@code /api/v1/admin} and everything below it → {@code ROLE_ADMIN} only;
 *       {@code /api/v1/organiser[/**]} → {@code ROLE_ORGANISER} only (an admin is <em>not</em> an organiser); every
 *       method. They come before the public rules, so no future public rule can open these namespaces by accident.
 *       {@code /api/v1/users/me} → any authenticated user. <b>Everything else requires authentication.</b></li>
 *   <li><b>API documentation</b> (T020): {@code GET} on the springdoc paths ({@link #API_DOCS_PATHS}) is public only if
 *       {@code springdoc.api-docs.enabled=true} (the {@code api-docs} profile, local development only). By default the
 *       rule is not added and those paths need authentication like any other path.</li>
 *   <li><b>401/403</b> are written as ProblemDetails by {@link ProblemDetailSecurityHandler}, installed both as the
 *       general entry point/access-denied handler and as the resource server's own (which otherwise defaults to
 *       Spring's {@code BearerTokenAuthenticationEntryPoint} with an empty body).</li>
 *   <li><b>CORS</b> for {@code /api/**} from {@link CorsProperties} (exact origins only, no credentials).</li>
 * </ul>
 *
 * <p>Filter order: Boot registers this chain at order {@code -100}; {@link CorrelationIdFilter} runs earlier
 * ({@link CorrelationIdFilter#ORDER}), so security responses already carry the request's correlation ID.
 */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(CorsProperties.class)
@Import(JwtConfiguration.class)
public class SecurityConfiguration {

    /**
     * Public registration/login paths; a bearer token is ignored there (registration and login never need, and must not
     * fail on, a token). Public so that the OpenAPI document (T020) marks exactly these operations as public.
     */
    public static final String TOKENLESS_PATHS = "/api/v1/auth/**";

    /** {@code GET} on these is public (catalogue). Public for the OpenAPI document (T020). */
    public static final String[] PUBLIC_CATALOGUE_GET_PATHS = {
            "/api/v1/events", "/api/v1/events/**", "/api/v1/flash-sales", "/api/v1/flash-sales/**"};

    /** Admin-only namespace (plan §5.1); {@code /**} also matches {@code /api/v1/admin} itself. */
    static final String ADMIN_PATHS = "/api/v1/admin/**";

    /** Organiser-only namespace (plan §5.1). */
    static final String ORGANISER_PATHS = "/api/v1/organiser/**";

    /** The caller's own profile: any authenticated role. */
    static final String CURRENT_USER_PATH = "/api/v1/users/me";

    /**
     * springdoc's OpenAPI document and Swagger UI resources (T020). Permitted ({@code GET} only) <b>only</b> when
     * {@code springdoc.api-docs.enabled=true}, which only the {@code api-docs} profile sets; otherwise they fall under
     * "authenticated" (401 without a token) and springdoc does not register them at all (404 with a token).
     */
    static final String[] API_DOCS_PATHS = {"/v3/api-docs", "/v3/api-docs/**", "/swagger-ui.html", "/swagger-ui/**"};

    /** Property that switches springdoc's endpoints on; {@code false} in {@code application.properties}. */
    static final String API_DOCS_ENABLED_PROPERTY = "springdoc.api-docs.enabled";

    /** Methods the API uses. Preflight {@code OPTIONS} is handled by the CORS filter itself. */
    static final List<String> CORS_ALLOWED_METHODS = List.of("GET", "HEAD", "POST", "PUT", "PATCH", "DELETE");

    /** Request headers browsers may send cross-origin; {@code Idempotency-Key} is required by plan §5.1. */
    static final List<String> CORS_ALLOWED_HEADERS = List.of(HttpHeaders.AUTHORIZATION, HttpHeaders.CONTENT_TYPE,
            HttpHeaders.ACCEPT, CorrelationIdFilter.HEADER, "Idempotency-Key");

    /** Response headers browser JavaScript may read. */
    static final List<String> CORS_EXPOSED_HEADERS = List.of(CorrelationIdFilter.HEADER, HttpHeaders.LOCATION);

    static final Duration CORS_MAX_AGE = Duration.ofHours(1);

    @Bean
    SecurityFilterChain apiSecurityFilterChain(HttpSecurity http,
            @Qualifier("handlerExceptionResolver") HandlerExceptionResolver handlerExceptionResolver,
            CorsConfigurationSource corsConfigurationSource, JwtDecoder jwtDecoder,
            @Value("${" + API_DOCS_ENABLED_PROPERTY + ":false}") boolean apiDocsEnabled) throws Exception {
        ProblemDetailSecurityHandler problemHandler = new ProblemDetailSecurityHandler(handlerExceptionResolver);
        http
                .csrf(AbstractHttpConfigurer::disable)
                .cors(cors -> cors.configurationSource(corsConfigurationSource))
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .requestCache(AbstractHttpConfigurer::disable)
                .formLogin(AbstractHttpConfigurer::disable)
                .httpBasic(AbstractHttpConfigurer::disable)
                .logout(AbstractHttpConfigurer::disable)
                .exceptionHandling(exceptions -> exceptions
                        .authenticationEntryPoint(problemHandler)
                        .accessDeniedHandler(problemHandler))
                .oauth2ResourceServer(resourceServer -> resourceServer
                        .bearerTokenResolver(bearerTokenResolver())
                        .authenticationEntryPoint(problemHandler)
                        .accessDeniedHandler(problemHandler)
                        .jwt(jwt -> jwt.decoder(jwtDecoder).jwtAuthenticationConverter(jwtAuthenticationConverter())))
                .authorizeHttpRequests(requests -> {
                    requests
                            .dispatcherTypeMatchers(DispatcherType.ERROR).permitAll()
                            .requestMatchers(ADMIN_PATHS).hasRole("ADMIN")
                            .requestMatchers(ORGANISER_PATHS).hasRole("ORGANISER")
                            .requestMatchers(CURRENT_USER_PATH).authenticated()
                            .requestMatchers(HttpMethod.GET, "/actuator/health").permitAll()
                            .requestMatchers(TOKENLESS_PATHS).permitAll()
                            .requestMatchers(HttpMethod.GET, PUBLIC_CATALOGUE_GET_PATHS).permitAll();
                    if (apiDocsEnabled) {
                        requests.requestMatchers(HttpMethod.GET, API_DOCS_PATHS).permitAll();
                    }
                    requests.anyRequest().authenticated();
                });
        return http.build();
    }

    /** Spring's converter (adds {@code FACTOR_BEARER}, principal name = {@code sub}) with TixRush's role mapping. */
    static JwtAuthenticationConverter jwtAuthenticationConverter() {
        JwtAuthenticationConverter converter = new JwtAuthenticationConverter();
        converter.setJwtGrantedAuthoritiesConverter(new JwtRoleAuthoritiesConverter());
        return converter;
    }

    /** Reads {@code Authorization: Bearer} only (Spring's default), and not at all on {@link #TOKENLESS_PATHS}. */
    static BearerTokenResolver bearerTokenResolver() {
        DefaultBearerTokenResolver headerOnly = new DefaultBearerTokenResolver();
        RequestMatcher tokenless = PathPatternRequestMatcher.pathPattern(TOKENLESS_PATHS);
        return request -> tokenless.matches(request) ? null : headerOnly.resolve(request);
    }

    @Bean
    CorsConfigurationSource corsConfigurationSource(CorsProperties corsProperties) {
        CorsConfiguration cors = new CorsConfiguration();
        cors.setAllowedOrigins(corsProperties.allowedOrigins());
        cors.setAllowedMethods(CORS_ALLOWED_METHODS);
        cors.setAllowedHeaders(CORS_ALLOWED_HEADERS);
        cors.setExposedHeaders(CORS_EXPOSED_HEADERS);
        cors.setAllowCredentials(false);
        cors.setMaxAge(CORS_MAX_AGE);

        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/api/**", cors);
        return source;
    }
}
