package com.tixrush.tixrush_backend.shared.security;

import java.time.Duration;
import java.util.List;

import jakarta.servlet.DispatcherType;

import com.tixrush.tixrush_backend.shared.web.CorrelationIdFilter;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;
import org.springframework.web.servlet.HandlerExceptionResolver;

/**
 * Secure-by-default HTTP security baseline (T014): one stateless {@link SecurityFilterChain} for the whole backend.
 *
 * <ul>
 *   <li><b>Stateless:</b> no HTTP session is created or used, and no request cache. Every request must carry its own
 *       credentials. (Bearer JWT authentication is added in T016/T017; until then no request can authenticate, so
 *       every protected path answers 401.)</li>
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
 *       authorised request is rendered rather than turned into a 401. <b>Everything else requires
 *       authentication.</b> Role rules are added in T017.</li>
 *   <li><b>401/403</b> are written as ProblemDetails by {@link ProblemDetailSecurityHandler}.</li>
 *   <li><b>CORS</b> for {@code /api/**} from {@link CorsProperties} (exact origins only, no credentials).</li>
 * </ul>
 *
 * <p>Filter order: Boot registers this chain at order {@code -100}; {@link CorrelationIdFilter} runs earlier
 * ({@link CorrelationIdFilter#ORDER}), so security responses already carry the request's correlation ID.
 */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(CorsProperties.class)
public class SecurityConfiguration {

    static final String[] PUBLIC_CATALOGUE_GET_PATHS = {
            "/api/v1/events", "/api/v1/events/**", "/api/v1/flash-sales", "/api/v1/flash-sales/**"};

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
            CorsConfigurationSource corsConfigurationSource) throws Exception {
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
                .authorizeHttpRequests(requests -> requests
                        .dispatcherTypeMatchers(DispatcherType.ERROR).permitAll()
                        .requestMatchers(HttpMethod.GET, "/actuator/health").permitAll()
                        .requestMatchers("/api/v1/auth/**").permitAll()
                        .requestMatchers(HttpMethod.GET, PUBLIC_CATALOGUE_GET_PATHS).permitAll()
                        .anyRequest().authenticated());
        return http.build();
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
