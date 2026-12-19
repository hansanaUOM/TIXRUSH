package com.tixrush.tixrush_backend.shared.security;

import java.io.IOException;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import com.tixrush.tixrush_backend.shared.api.GlobalExceptionHandler;
import com.tixrush.tixrush_backend.shared.error.BusinessException;
import com.tixrush.tixrush_backend.shared.error.ErrorCode;

import org.springframework.http.HttpHeaders;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.access.AccessDeniedHandler;
import org.springframework.web.servlet.HandlerExceptionResolver;

/**
 * Writes the 401 and 403 responses of the Spring Security filter chain as the same RFC 9457 ProblemDetails that
 * {@link GlobalExceptionHandler} produces for everything else.
 *
 * <p>Why a dedicated handler: Spring Security rejects requests inside a servlet filter, before Spring MVC's
 * {@code DispatcherServlet} runs, so {@code @RestControllerAdvice} never sees those exceptions. Instead of building
 * JSON here a second time, this class hands a {@link BusinessException} with {@link ErrorCode#UNAUTHENTICATED} or
 * {@link ErrorCode#ACCESS_DENIED} to Spring MVC's {@link HandlerExceptionResolver}, which routes it to
 * {@code GlobalExceptionHandler}. The response therefore gets exactly the usual format: {@code application/problem+json}
 * with {@code title}, {@code status}, {@code detail}, {@code code}, and the {@code correlationId} that
 * {@code CorrelationIdFilter} stored on the request before the security filters ran (no second ID is generated).
 *
 * <p>The client sees only fixed, generic texts. The Spring Security exception (which may describe credentials or
 * internal rules) never reaches the response.
 */
public class ProblemDetailSecurityHandler implements AuthenticationEntryPoint, AccessDeniedHandler {

    static final String UNAUTHENTICATED_DETAIL = "Authentication is required to access this resource.";
    static final String ACCESS_DENIED_DETAIL = "You do not have permission to access this resource.";

    /** RFC 9110 requires a challenge on every 401; the API uses bearer tokens (decision D-06). */
    static final String BEARER_CHALLENGE = "Bearer";

    private final HandlerExceptionResolver handlerExceptionResolver;

    public ProblemDetailSecurityHandler(HandlerExceptionResolver handlerExceptionResolver) {
        this.handlerExceptionResolver = handlerExceptionResolver;
    }

    /** 401: the request is not authenticated (or its authentication failed). */
    @Override
    public void commence(HttpServletRequest request, HttpServletResponse response,
            AuthenticationException authException) throws IOException {
        if (!response.isCommitted()) {
            response.setHeader(HttpHeaders.WWW_AUTHENTICATE, BEARER_CHALLENGE);
        }
        write(request, response, new BusinessException(ErrorCode.UNAUTHENTICATED, UNAUTHENTICATED_DETAIL));
    }

    /** 403: the request is authenticated but not allowed. */
    @Override
    public void handle(HttpServletRequest request, HttpServletResponse response,
            AccessDeniedException accessDeniedException) throws IOException {
        write(request, response, new BusinessException(ErrorCode.ACCESS_DENIED, ACCESS_DENIED_DETAIL));
    }

    private void write(HttpServletRequest request, HttpServletResponse response, BusinessException problem)
            throws IOException {
        if (response.isCommitted()) {
            return;
        }
        if (handlerExceptionResolver.resolveException(request, response, null, problem) == null
                && !response.isCommitted()) {
            // No resolver produced a body (should not happen): still answer with the right status.
            response.setStatus(problem.status().value());
            response.flushBuffer();
        }
    }
}
