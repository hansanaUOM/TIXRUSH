package com.tixrush.tixrush_backend.shared.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;

import com.tixrush.tixrush_backend.shared.api.GlobalExceptionHandler;
import com.tixrush.tixrush_backend.shared.error.ConflictException;
import com.tixrush.tixrush_backend.shared.error.ErrorCode;
import com.tixrush.tixrush_backend.shared.error.NotFoundException;
import com.tixrush.tixrush_backend.shared.security.SecurityConfiguration;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.RequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * MVC slice test (no database): the real {@link CorrelationIdFilter} bean is registered by {@code @WebMvcTest} and
 * applied by MockMvc. Requests go to a test-only controller nested in this class.
 */
@WebMvcTest(controllers = CorrelationIdWebTest.CorrelationTestController.class)
// T014: the real security filter chain applies; requests run as an authenticated user, because this test is
// about error/correlation handling, not access rules (those are covered by SecurityConfigurationWebTest).
@Import({CorrelationIdWebTest.CorrelationTestController.class, SecurityConfiguration.class})
@WithMockUser
@ExtendWith(OutputCaptureExtension.class)
class CorrelationIdWebTest {

    private static final String BASE = "/test/correlation";
    private static final String HEADER = CorrelationIdFilter.HEADER;

    @Autowired
    private MockMvc mockMvc;

    // --- Successful responses --------------------------------------------------------------------------------

    @Test
    void successfulResponseEchoesValidSuppliedIdAndExposesItInMdc() throws Exception {
        MvcResult result = mockMvc.perform(get(BASE + "/ok").header(HEADER, "demo-123"))
                .andExpect(status().isOk())
                .andReturn();

        assertThat(result.getResponse().getHeader(HEADER)).isEqualTo("demo-123");
        assertThat(result.getResponse().getContentAsString()).isEqualTo("mdc=demo-123");
    }

    @Test
    void successfulResponseWithoutHeaderGetsGeneratedUuid() throws Exception {
        MvcResult result = mockMvc.perform(get(BASE + "/ok")).andExpect(status().isOk()).andReturn();

        String id = result.getResponse().getHeader(HEADER);
        assertIsUuid(id);
        assertThat(result.getResponse().getContentAsString()).isEqualTo("mdc=" + id);
    }

    @Test
    void invalidSuppliedIdIsReplacedInHeaderAndMdc() throws Exception {
        MvcResult result = mockMvc.perform(get(BASE + "/ok").header(HEADER, "bad id\r\nX-Evil: 1"))
                .andExpect(status().isOk())
                .andReturn();

        String id = result.getResponse().getHeader(HEADER);
        assertIsUuid(id);
        assertThat(result.getResponse().getContentAsString()).isEqualTo("mdc=" + id);
        assertThat(result.getResponse().getHeader("X-Evil")).isNull();
    }

    // --- ProblemDetail responses ---------------------------------------------------------------------------------

    @Test
    void problemDetailCarriesTheSuppliedId() throws Exception {
        String id = problemCorrelationId(get(BASE + "/missing").header(HEADER, "demo-123"), 404, ErrorCode.NOT_FOUND);

        assertThat(id).isEqualTo("demo-123");
    }

    @Test
    void problemDetailCarriesTheGeneratedIdWhenNoneSupplied() throws Exception {
        assertIsUuid(problemCorrelationId(get(BASE + "/missing"), 404, ErrorCode.NOT_FOUND));
    }

    @Test
    void problemDetailCarriesTheReplacementIdWhenSuppliedIdIsInvalid() throws Exception {
        String tooLong = "x".repeat(CorrelationIdFilter.MAX_LENGTH + 1);

        String id = problemCorrelationId(get(BASE + "/missing").header(HEADER, tooLong), 404, ErrorCode.NOT_FOUND);

        assertIsUuid(id);
    }

    @Test
    void everyKindOfProblemResponseCarriesTheHeaderId() throws Exception {
        problemCorrelationId(post(BASE + "/conflict").header(HEADER, "c-1"), 409, ErrorCode.SOLD_OUT);
        problemCorrelationId(post(BASE + "/validated").header(HEADER, "c-2").contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\": \"\"}"), 400, ErrorCode.VALIDATION_FAILED);
        problemCorrelationId(post(BASE + "/validated").header(HEADER, "c-3").contentType(MediaType.APPLICATION_JSON)
                .content("{not json"), 400, ErrorCode.INVALID_REQUEST);
        problemCorrelationId(delete(BASE + "/ok").header(HEADER, "c-4"), 405, ErrorCode.METHOD_NOT_ALLOWED);
        problemCorrelationId(get(BASE + "/no-such-path").header(HEADER, "c-5"), 404, ErrorCode.NOT_FOUND);
        problemCorrelationId(get(BASE + "/unexpected").header(HEADER, "c-6"), 500, ErrorCode.INTERNAL_ERROR);
    }

    // --- MDC lifecycle ------------------------------------------------------------------------------------------

    @Test
    void mdcIsCleanedAfterEachRequestOnTheReusedTestThread() throws Exception {
        mockMvc.perform(get(BASE + "/ok").header(HEADER, "demo-123"));
        assertThat(MDC.get(CorrelationIdFilter.MDC_KEY)).isNull();

        MvcResult next = mockMvc.perform(get(BASE + "/ok")).andReturn();
        assertThat(next.getResponse().getContentAsString()).isNotEqualTo("mdc=demo-123");
        assertThat(MDC.get(CorrelationIdFilter.MDC_KEY)).isNull();
    }

    // --- Logging -------------------------------------------------------------------------------------------------

    @Test
    void logLinesWrittenDuringARequestContainTheCorrelationId(CapturedOutput output) throws Exception {
        mockMvc.perform(get(BASE + "/ok").header(HEADER, "log-demo-42"));

        assertThat(output.getOut()).containsPattern(
                "\\[correlationId=log-demo-42\\] .*CorrelationIdWebTest.*handling ok request");
    }

    @Test
    void unexpectedErrorIsLoggedWithTheCorrelationId(CapturedOutput output) throws Exception {
        mockMvc.perform(get(BASE + "/unexpected").header(HEADER, "err-77"));

        assertThat(output.getOut()).containsPattern(
                "ERROR .*\\[correlationId=err-77\\] .*Unexpected error while handling uri=" + BASE + "/unexpected");
    }

    @Test
    void logLinesOutsideARequestHaveNoCorrelationMarker(CapturedOutput output) {
        LoggerFactory.getLogger(CorrelationIdWebTest.class).info("outside any request");

        String line = output.getOut().lines().filter(l -> l.contains("outside any request")).findFirst().orElseThrow();
        assertThat(line).doesNotContain("correlationId");
    }

    // --- Handler without the filter ----------------------------------------------------------------------------

    @Test
    void handlerOmitsCorrelationIdWhenFilterDidNotRun() throws Exception {
        MockMvc withoutFilter = MockMvcBuilders.standaloneSetup(new CorrelationTestController())
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();

        withoutFilter.perform(get(BASE + "/missing"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("NOT_FOUND"))
                .andExpect(jsonPath("$.correlationId").doesNotExist());
    }

    // --- Helpers ---------------------------------------------------------------------------------------------------

    /** Asserts a ProblemDetail response whose {@code correlationId} equals its header; returns that ID. */
    private String problemCorrelationId(RequestBuilder request, int status, ErrorCode code) throws Exception {
        MvcResult result = mockMvc.perform(request)
                .andExpect(status().is(status))
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value(code.name()))
                .andReturn();
        String header = result.getResponse().getHeader(HEADER);
        assertThat(header).as("X-Correlation-Id header").isNotBlank();
        jsonPath("$.correlationId").value(header).match(result);
        return header;
    }

    private static void assertIsUuid(String value) {
        assertThat(value).isNotNull();
        assertThat(UUID.fromString(value).toString()).isEqualTo(value);
    }

    record NameRequest(@NotBlank String name) {
    }

    @RestController
    @RequestMapping(BASE)
    static class CorrelationTestController {

        private static final Logger log = LoggerFactory.getLogger(CorrelationIdWebTest.class);

        @GetMapping("/ok")
        String ok() {
            log.info("handling ok request");
            return "mdc=" + MDC.get(CorrelationIdFilter.MDC_KEY);
        }

        @GetMapping("/missing")
        String missing() {
            throw new NotFoundException("Item was not found.");
        }

        @PostMapping("/conflict")
        void conflict() {
            throw new ConflictException(ErrorCode.SOLD_OUT, "Sold out.");
        }

        @PostMapping("/validated")
        String validated(@Valid @RequestBody NameRequest request) {
            return "ok";
        }

        @GetMapping("/unexpected")
        String unexpected() {
            throw new IllegalStateException("internal detail");
        }
    }
}
