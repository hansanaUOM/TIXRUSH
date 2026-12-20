package com.tixrush.tixrush_backend.shared.api;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

import com.tixrush.tixrush_backend.shared.error.BusinessException;
import com.tixrush.tixrush_backend.shared.error.ErrorCode;
import com.tixrush.tixrush_backend.shared.web.CorrelationIdFilter;

import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.MessageSourceResolvable;
import org.springframework.core.MethodParameter;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.util.StringUtils;
import org.springframework.validation.FieldError;
import org.springframework.validation.ObjectError;
import org.springframework.validation.method.ParameterErrors;
import org.springframework.validation.method.ParameterValidationResult;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

/**
 * Turns every exception raised while handling a Spring MVC request into an RFC 9457 {@link ProblemDetail}
 * ({@code application/problem+json}) with a machine-readable {@code code} property (decision D-05).
 *
 * <ul>
 *   <li>Spring MVC's own exceptions (malformed JSON, unsupported method or media type, unknown path, type mismatch,
 *       ...) are handled by {@link ResponseEntityExceptionHandler}, which builds a ProblemDetail with Spring's fixed,
 *       safe detail texts. Their code is derived from the status ({@link ErrorCode#forFrameworkStatus(int)}).</li>
 *   <li>Bean Validation failures get {@code VALIDATION_FAILED} plus an {@code errors} array of
 *       {@link FieldValidationError}, sorted by field then message.</li>
 *   <li>{@link BusinessException}s use their own code, status and client-facing message.</li>
 *   <li>Anything else, and any 5xx, becomes a generic {@code INTERNAL_ERROR}: the exception is logged here once with
 *       its stack trace, and nothing from it reaches the response.</li>
 * </ul>
 *
 * <p>All responses pass through {@link #createResponseEntity}, the single place where common properties are added:
 * {@code code} and {@code correlationId} (T011).
 *
 * <p>Scope: only exceptions thrown inside Spring MVC handler processing reach this class. Spring Security rejects
 * requests in a servlet filter, before MVC; its 401/403 responses are produced by
 * {@code shared.security.ProblemDetailSecurityHandler}, which routes a {@link BusinessException} through Spring MVC's
 * exception resolvers to this class, so the format is identical. Security exceptions raised during MVC handling are
 * rethrown to that filter chain ({@link #rethrowSecurityException}).
 */
@RestControllerAdvice
public class GlobalExceptionHandler extends ResponseEntityExceptionHandler {

    public static final String CODE_PROPERTY = "code";
    public static final String ERRORS_PROPERTY = "errors";
    public static final String CORRELATION_ID_PROPERTY = "correlationId";

    static final String VALIDATION_DETAIL = "One or more request values are invalid.";
    static final String INTERNAL_ERROR_DETAIL = "An unexpected error occurred. Please try again later.";

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    private static final Comparator<FieldValidationError> ERROR_ORDER = Comparator
            .comparing(FieldValidationError::field)
            .thenComparing(FieldValidationError::message);

    /** RFC 9110 requires a challenge on every 401; the API authenticates with bearer tokens (decision D-06). */
    public static final String BEARER_CHALLENGE = "Bearer";

    @ExceptionHandler(BusinessException.class)
    ResponseEntity<Object> handleBusinessException(BusinessException ex, WebRequest request) {
        ProblemDetail body = ProblemDetail.forStatusAndDetail(ex.status(), ex.getMessage());
        body.setProperty(CODE_PROPERTY, ex.errorCode().name());
        HttpHeaders headers = new HttpHeaders();
        if (ex.status() == HttpStatus.UNAUTHORIZED) {
            headers.set(HttpHeaders.WWW_AUTHENTICATE, BEARER_CHALLENGE);
        }
        return handleExceptionInternal(ex, body, headers, ex.status(), request);
    }

    /**
     * Spring Security exceptions raised during MVC handling (e.g. by method security) are not errors of this handler:
     * rethrowing them lets them propagate to Spring Security's {@code ExceptionTranslationFilter}, whose
     * {@code ProblemDetailSecurityHandler} answers 401/403 (and decides between them). Without this method the
     * catch-all below would turn them into a 500.
     */
    @ExceptionHandler({AccessDeniedException.class, AuthenticationException.class})
    void rethrowSecurityException(RuntimeException ex) {
        throw ex;
    }

    @ExceptionHandler(Exception.class)
    ResponseEntity<Object> handleUnexpectedException(Exception ex, WebRequest request) {
        return handleExceptionInternal(ex, null, new HttpHeaders(), ErrorCode.INTERNAL_ERROR.status(), request);
    }

    @Override
    protected ResponseEntity<Object> handleMethodArgumentNotValid(MethodArgumentNotValidException ex,
            HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        List<FieldValidationError> errors = new ArrayList<>();
        for (FieldError error : ex.getBindingResult().getFieldErrors()) {
            errors.add(new FieldValidationError(error.getField(), message(error)));
        }
        for (ObjectError error : ex.getBindingResult().getGlobalErrors()) {
            errors.add(new FieldValidationError(error.getObjectName(), message(error)));
        }
        return validationFailed(ex, errors, headers, status, request);
    }

    @Override
    protected ResponseEntity<Object> handleHandlerMethodValidationException(HandlerMethodValidationException ex,
            HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        if (status.is5xxServerError()) {
            // Return-value validation failed: a server bug, not a client error.
            return handleExceptionInternal(ex, null, headers, status, request);
        }
        List<FieldValidationError> errors = new ArrayList<>();
        for (ParameterValidationResult result : ex.getParameterValidationResults()) {
            String parameter = clientName(result.getMethodParameter());
            if (result instanceof ParameterErrors parameterErrors) {
                for (FieldError error : parameterErrors.getFieldErrors()) {
                    errors.add(new FieldValidationError(error.getField(), message(error)));
                }
                for (ObjectError error : parameterErrors.getGlobalErrors()) {
                    errors.add(new FieldValidationError(parameter, message(error)));
                }
            } else {
                for (MessageSourceResolvable error : result.getResolvableErrors()) {
                    errors.add(new FieldValidationError(parameter, message(error)));
                }
            }
        }
        for (MessageSourceResolvable error : ex.getCrossParameterValidationResults()) {
            errors.add(new FieldValidationError("", message(error)));
        }
        return validationFailed(ex, errors, headers, status, request);
    }

    /** Logs every 5xx once, with its stack trace, and replaces its body with a generic one. */
    @Override
    protected @Nullable ResponseEntity<Object> handleExceptionInternal(Exception ex, @Nullable Object body,
            HttpHeaders headers, HttpStatusCode statusCode, WebRequest request) {
        if (statusCode.is5xxServerError()) {
            log.error("Unexpected error while handling {}", request.getDescription(false), ex);
            ProblemDetail generic = ProblemDetail.forStatusAndDetail(statusCode, INTERNAL_ERROR_DETAIL);
            generic.setProperty(CODE_PROPERTY, ErrorCode.INTERNAL_ERROR.name());
            body = generic;
        }
        return super.handleExceptionInternal(ex, body, headers, statusCode, request);
    }

    /**
     * Single exit point: guarantees every ProblemDetail carries a {@code code}, and the request's correlation ID (the
     * same value as the {@code X-Correlation-Id} response header, set by {@link CorrelationIdFilter}). No ID is
     * generated here: if the filter did not run for this request, {@code correlationId} is simply omitted.
     */
    @Override
    protected ResponseEntity<Object> createResponseEntity(@Nullable Object body, HttpHeaders headers,
            HttpStatusCode statusCode, WebRequest request) {
        if (body instanceof ProblemDetail problem) {
            Map<String, Object> properties = problem.getProperties();
            if (properties == null || !properties.containsKey(CODE_PROPERTY)) {
                problem.setProperty(CODE_PROPERTY, ErrorCode.forFrameworkStatus(statusCode.value()).name());
            }
            if (request.getAttribute(CorrelationIdFilter.REQUEST_ATTRIBUTE,
                    RequestAttributes.SCOPE_REQUEST) instanceof String correlationId) {
                problem.setProperty(CORRELATION_ID_PROPERTY, correlationId);
            }
        }
        return super.createResponseEntity(body, headers, statusCode, request);
    }

    private ResponseEntity<Object> validationFailed(Exception ex, List<FieldValidationError> errors,
            HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        errors.sort(ERROR_ORDER);
        ProblemDetail body = ProblemDetail.forStatusAndDetail(status, VALIDATION_DETAIL);
        body.setProperty(CODE_PROPERTY, ErrorCode.VALIDATION_FAILED.name());
        body.setProperty(ERRORS_PROPERTY, List.copyOf(errors));
        return handleExceptionInternal(ex, body, headers, status, request);
    }

    private static String message(MessageSourceResolvable error) {
        String message = error.getDefaultMessage();
        return StringUtils.hasText(message) ? message : "is invalid";
    }

    /** The name the client used: the {@code @RequestParam}/{@code @PathVariable}/{@code @RequestHeader} name. */
    private static String clientName(MethodParameter parameter) {
        RequestParam requestParam = parameter.getParameterAnnotation(RequestParam.class);
        PathVariable pathVariable = parameter.getParameterAnnotation(PathVariable.class);
        RequestHeader requestHeader = parameter.getParameterAnnotation(RequestHeader.class);
        String declared = requestParam != null ? firstText(requestParam.name(), requestParam.value())
                : pathVariable != null ? firstText(pathVariable.name(), pathVariable.value())
                : requestHeader != null ? firstText(requestHeader.name(), requestHeader.value())
                : null;
        if (declared != null) {
            return declared;
        }
        String name = parameter.getParameterName();
        return name != null ? name : "arg" + parameter.getParameterIndex();
    }

    private static @Nullable String firstText(String name, String value) {
        return StringUtils.hasText(name) ? name : StringUtils.hasText(value) ? value : null;
    }
}
