package com.tixrush.tixrush_backend.shared.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import jakarta.servlet.DispatcherType;
import jakarta.servlet.ServletException;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.MDC;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

/** Unit tests of the filter in isolation (no Spring context, no database). */
class CorrelationIdFilterTest {

    private final CorrelationIdFilter filter = new CorrelationIdFilter();

    @AfterEach
    void clearMdc() {
        MDC.clear();
    }

    @Test
    void validSuppliedIdIsPreservedExactly() throws Exception {
        Result result = run(request("demo-123"));

        assertThat(result.header()).isEqualTo("demo-123");
        assertThat(result.mdcDuringChain()).isEqualTo("demo-123");
        assertThat(result.attribute()).isEqualTo("demo-123");
    }

    @Test
    void acceptsUuidsAndIdsOfExactlyMaximumLength() throws Exception {
        String uuid = UUID.randomUUID().toString();
        String longest = "a".repeat(CorrelationIdFilter.MAX_LENGTH);

        assertThat(run(request(uuid)).header()).isEqualTo(uuid);
        assertThat(run(request(longest)).header()).isEqualTo(longest);
        assertThat(run(request("Trace_01.abc-Z")).header()).isEqualTo("Trace_01.abc-Z");
    }

    @Test
    void missingIdIsReplacedByGeneratedUuid() throws Exception {
        Result result = run(new MockHttpServletRequest("GET", "/x"));

        assertIsUuid(result.header());
        assertThat(result.mdcDuringChain()).isEqualTo(result.header());
        assertThat(result.attribute()).isEqualTo(result.header());
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "", " ", "   ", "demo 123", " demo-123", "demo-123 ",
            "abc\r\nX-Injected: yes", "abc\ninjected log line", "abc\rdef", "tab\there", "nul\u0000byte",
            "esc\u001b[31m", "semi;colon", "a/b", "a:b", "<script>", "quote\"d", "comma,separated",
            "ünïcödé", "emoji-😀", "percent%0d%0a"})
    void invalidIdIsReplacedNotEchoed(String invalid) throws Exception {
        Result result = run(request(invalid));

        assertIsUuid(result.header());
        assertThat(result.header()).isNotEqualTo(invalid);
        assertThat(result.mdcDuringChain()).isEqualTo(result.header());
    }

    @Test
    void tooLongIdIsReplacedNotTruncated() throws Exception {
        String tooLong = "a".repeat(CorrelationIdFilter.MAX_LENGTH + 1);

        Result result = run(request(tooLong));

        assertIsUuid(result.header());
        assertThat(tooLong).doesNotStartWith(result.header());
    }

    @Test
    void repeatedHeaderIsTreatedAsInvalid() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/x");
        request.addHeader(CorrelationIdFilter.HEADER, "first-id");
        request.addHeader(CorrelationIdFilter.HEADER, "second-id");

        assertIsUuid(run(request).header());
    }

    @Test
    void eachRequestWithoutHeaderGetsItsOwnId() throws Exception {
        String first = run(new MockHttpServletRequest("GET", "/x")).header();
        String second = run(new MockHttpServletRequest("GET", "/x")).header();

        assertThat(first).isNotEqualTo(second);
    }

    @Test
    void mdcEntryIsRemovedAfterRequestAndNotInheritedByNextRequestOnSameThread() throws Exception {
        run(request("demo-123"));
        assertThat(MDC.get(CorrelationIdFilter.MDC_KEY)).isNull();

        Result next = run(new MockHttpServletRequest("GET", "/x"));
        assertThat(next.mdcDuringChain()).isNotEqualTo("demo-123");
        assertIsUuid(next.mdcDuringChain());
        assertThat(MDC.get(CorrelationIdFilter.MDC_KEY)).isNull();
    }

    @Test
    void mdcEntryIsRemovedEvenWhenTheChainThrows() {
        MockFilterChain failingChain = new MockFilterChain() {
            @Override
            public void doFilter(jakarta.servlet.ServletRequest request, jakarta.servlet.ServletResponse response)
                    throws ServletException {
                throw new ServletException("boom");
            }
        };

        assertThatThrownBy(() -> filter.doFilter(request("demo-123"), new MockHttpServletResponse(), failingChain))
                .isInstanceOf(ServletException.class);
        assertThat(MDC.get(CorrelationIdFilter.MDC_KEY)).isNull();
    }

    @Test
    void preExistingMdcValueIsRestoredAfterRequest() throws Exception {
        MDC.put(CorrelationIdFilter.MDC_KEY, "outer-id");

        Result result = run(request("demo-123"));

        assertThat(result.mdcDuringChain()).isEqualTo("demo-123");
        assertThat(MDC.get(CorrelationIdFilter.MDC_KEY)).isEqualTo("outer-id");
    }

    @Test
    void errorDispatchOfTheSameRequestReusesItsId() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/x");
        String original = run(request).header();

        request.setDispatcherType(DispatcherType.ERROR);
        request.addHeader(CorrelationIdFilter.HEADER, "other-id");
        Result errorDispatch = run(request);

        assertThat(errorDispatch.header()).isEqualTo(original);
        assertThat(errorDispatch.mdcDuringChain()).isEqualTo(original);
    }

    @Test
    void validationRules() {
        assertThat(CorrelationIdFilter.isValid("demo-123")).isTrue();
        assertThat(CorrelationIdFilter.isValid(null)).isFalse();
        assertThat(CorrelationIdFilter.isValid("")).isFalse();
        assertThat(CorrelationIdFilter.isValid("a\nb")).isFalse();
        assertThat(CorrelationIdFilter.isValid("a".repeat(65))).isFalse();
    }

    private static MockHttpServletRequest request(String correlationId) {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/x");
        request.addHeader(CorrelationIdFilter.HEADER, correlationId);
        return request;
    }

    private Result run(MockHttpServletRequest request) throws Exception {
        AtomicReference<String> mdcDuringChain = new AtomicReference<>();
        MockFilterChain chain = new MockFilterChain() {
            @Override
            public void doFilter(jakarta.servlet.ServletRequest req, jakarta.servlet.ServletResponse res) {
                mdcDuringChain.set(MDC.get(CorrelationIdFilter.MDC_KEY));
            }
        };
        MockHttpServletResponse response = new MockHttpServletResponse();
        filter.doFilter(request, response, chain);
        return new Result(response.getHeader(CorrelationIdFilter.HEADER), mdcDuringChain.get(),
                CorrelationIdFilter.currentId(request));
    }

    private static void assertIsUuid(String value) {
        assertThat(value).isNotNull();
        assertThat(UUID.fromString(value).toString()).isEqualTo(value);
    }

    private record Result(String header, String mdcDuringChain, String attribute) {
    }
}
