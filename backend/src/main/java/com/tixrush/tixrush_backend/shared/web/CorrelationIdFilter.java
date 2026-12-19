package com.tixrush.tixrush_backend.shared.web;

import java.io.IOException;
import java.util.Enumeration;
import java.util.UUID;
import java.util.regex.Pattern;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Gives every HTTP request a correlation ID (NFR-07, decision D-23) and makes it visible in three places: the
 * {@value #HEADER} response header, the SLF4J MDC key {@value #MDC_KEY} (so every log line written while handling the
 * request carries it), and the {@value #REQUEST_ATTRIBUTE} request attribute (read by the global error handler to put
 * the same ID into ProblemDetail responses).
 *
 * <p><b>Accepted client IDs:</b> exactly one {@value #HEADER} header whose value matches
 * {@code [A-Za-z0-9._-]{1,64}} (for example {@code demo-123} or a UUID). Anything else (missing, blank, repeated,
 * longer than {@value #MAX_LENGTH} characters, or containing spaces, control characters, CR/LF or other symbols) is
 * ignored, never truncated or echoed, and a random UUID is generated instead. The strict character set prevents
 * header and log injection.
 *
 * <p><b>Scope:</b> the MDC entry is bound to the request thread only. It is removed (or the previous value restored)
 * in a {@code finally} block, so pooled threads never carry a stale ID. Work handed to other threads (executors,
 * {@code @Async}, scheduled jobs) does not inherit it; propagating it there needs deliberate handling when such code is
 * introduced. Error and async dispatches of the same request reuse the ID stored in the request attribute.
 *
 * <p>Runs early (after Spring's character-encoding filter, before any security or application filter) so that even
 * requests rejected by later filters get the header.
 */
@Component
@Order(CorrelationIdFilter.ORDER)
public class CorrelationIdFilter extends OncePerRequestFilter {

    public static final String HEADER = "X-Correlation-Id";
    public static final String MDC_KEY = "correlationId";
    public static final String REQUEST_ATTRIBUTE = CorrelationIdFilter.class.getName() + ".correlationId";
    public static final int MAX_LENGTH = 64;
    public static final int ORDER = Ordered.HIGHEST_PRECEDENCE + 10;

    private static final Pattern VALID_ID = Pattern.compile("[A-Za-z0-9._-]{1," + MAX_LENGTH + "}");
    private static final Logger log = LoggerFactory.getLogger(CorrelationIdFilter.class);

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String correlationId = resolve(request);
        request.setAttribute(REQUEST_ATTRIBUTE, correlationId);
        response.setHeader(HEADER, correlationId);

        String previous = MDC.get(MDC_KEY);
        MDC.put(MDC_KEY, correlationId);
        try {
            chain.doFilter(request, response);
        } finally {
            if (previous == null) {
                MDC.remove(MDC_KEY);
            } else {
                MDC.put(MDC_KEY, previous);
            }
        }
    }

    /** Also handle error and async dispatches, so their responses carry the same header and log context. */
    @Override
    protected boolean shouldNotFilterErrorDispatch() {
        return false;
    }

    @Override
    protected boolean shouldNotFilterAsyncDispatch() {
        return false;
    }

    /** Whether a client-supplied value is acceptable as a correlation ID. */
    public static boolean isValid(@Nullable String value) {
        return value != null && VALID_ID.matcher(value).matches();
    }

    /** The correlation ID of the request, or {@code null} if the filter has not run for it. */
    public static @Nullable String currentId(HttpServletRequest request) {
        return request.getAttribute(REQUEST_ATTRIBUTE) instanceof String id ? id : null;
    }

    private static String resolve(HttpServletRequest request) {
        String existing = currentId(request);
        if (existing != null) {
            return existing; // error or async dispatch of a request that already has an ID
        }
        String supplied = null;
        int count = 0;
        Enumeration<String> values = request.getHeaders(HEADER);
        while (values != null && values.hasMoreElements()) {
            supplied = values.nextElement();
            count++;
        }
        if (count == 1 && isValid(supplied)) {
            return supplied;
        }
        if (count > 0) {
            // Never log the rejected value itself: it is untrusted and may contain log-injection payloads.
            log.debug("Ignoring invalid {} header; generated a new correlation ID", HEADER);
        }
        return UUID.randomUUID().toString();
    }
}
