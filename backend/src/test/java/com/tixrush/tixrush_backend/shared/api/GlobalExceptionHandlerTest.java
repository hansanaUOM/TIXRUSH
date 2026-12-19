package com.tixrush.tixrush_backend.shared.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.tixrush.tixrush_backend.shared.error.BusinessException;
import com.tixrush.tixrush_backend.shared.error.ConflictException;
import com.tixrush.tixrush_backend.shared.error.ErrorCode;
import com.tixrush.tixrush_backend.shared.error.NotFoundException;
import com.tixrush.tixrush_backend.shared.web.CorrelationIdFilter;
import com.tixrush.tixrush_backend.shared.security.SecurityConfiguration;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * MVC slice test (no database) for {@link GlobalExceptionHandler}. Requests go to a test-only controller nested in
 * this class; Spring Boot's test type filter keeps it out of every other application context.
 */
@WebMvcTest(controllers = GlobalExceptionHandlerTest.ErrorTestController.class)
// T014: the real security filter chain applies; requests run as an authenticated user, because this test is
// about error/correlation handling, not access rules (those are covered by SecurityConfigurationWebTest).
@Import({GlobalExceptionHandlerTest.ErrorTestController.class, SecurityConfiguration.class})
@WithMockUser
@ExtendWith(OutputCaptureExtension.class)
class GlobalExceptionHandlerTest {

    private static final String BASE = "/test/errors";
    private static final String SENSITIVE = "SELECT password_hash FROM users WHERE email='a@b.c'"
            + " -- jdbc:mysql://db-internal:3306/tixrush_db user=tixrush_app";

    @Autowired
    private MockMvc mockMvc;

    // --- Bean Validation -------------------------------------------------------------------------------------

    @Test
    void singleInvalidFieldReturnsValidationProblem() throws Exception {
        String body = """
                {"name": "Alice", "email": "not-an-email", "quantity": 2}""";

        assertNoLeaks(problem(post(BASE + "/validated").contentType(MediaType.APPLICATION_JSON).content(body),
                400, ErrorCode.VALIDATION_FAILED)
                .andExpect(jsonPath("$.errors", hasSize(1)))
                .andExpect(jsonPath("$.errors[0].field").value("email"))
                .andExpect(jsonPath("$.errors[0].message").value("must be a well-formed email address")))
                .andExpect(content().string(org.hamcrest.Matchers.not(containsString("not-an-email"))));
    }

    @Test
    void multipleInvalidFieldsAreAllReportedInDeterministicOrder() throws Exception {
        String body = """
                {"name": " ", "email": "", "quantity": 99}""";

        assertNoLeaks(problem(post(BASE + "/validated").contentType(MediaType.APPLICATION_JSON).content(body),
                400, ErrorCode.VALIDATION_FAILED)
                .andExpect(jsonPath("$.detail").value(GlobalExceptionHandler.VALIDATION_DETAIL))
                .andExpect(jsonPath("$.errors", hasSize(3)))
                .andExpect(jsonPath("$.errors[0].field").value("email"))
                .andExpect(jsonPath("$.errors[0].message").value("must not be blank"))
                .andExpect(jsonPath("$.errors[1].field").value("name"))
                .andExpect(jsonPath("$.errors[1].message").value("must not be blank"))
                .andExpect(jsonPath("$.errors[2].field").value("quantity"))
                .andExpect(jsonPath("$.errors[2].message").value("must be less than or equal to 10")));
    }

    @Test
    void invalidRequestParameterReturnsValidationProblemWithClientParameterName() throws Exception {
        assertNoLeaks(problem(get(BASE + "/paged").param("size", "0"), 400, ErrorCode.VALIDATION_FAILED)
                .andExpect(jsonPath("$.errors", hasSize(1)))
                .andExpect(jsonPath("$.errors[0].field").value("size"))
                .andExpect(jsonPath("$.errors[0].message").value("must be greater than or equal to 1")));
    }

    // --- Malformed requests ----------------------------------------------------------------------------------

    @Test
    void malformedJsonReturnsInvalidRequestWithoutParserDetails() throws Exception {
        assertNoLeaks(problem(post(BASE + "/validated").contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\": \"Alice\", \"email\": "), 400, ErrorCode.INVALID_REQUEST))
                .andExpect(content().string(org.hamcrest.Matchers.not(containsString("end-of-input"))))
                .andExpect(content().string(org.hamcrest.Matchers.not(containsString("Alice"))));
    }

    @Test
    void incompatibleJsonValueReturnsInvalidRequestWithoutEchoingIt() throws Exception {
        assertNoLeaks(problem(post(BASE + "/validated").contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\": \"A\", \"email\": \"a@b.c\", \"quantity\": \"lots\"}"), 400,
                ErrorCode.INVALID_REQUEST))
                .andExpect(content().string(org.hamcrest.Matchers.not(containsString("lots"))))
                .andExpect(content().string(org.hamcrest.Matchers.not(containsString("deserialize"))));
    }

    @Test
    void pathVariableOfWrongTypeReturnsInvalidRequest() throws Exception {
        assertNoLeaks(problem(get(BASE + "/items/abc"), 400, ErrorCode.INVALID_REQUEST));
    }

    @Test
    void unsupportedMediaTypeReturns415() throws Exception {
        assertNoLeaks(problem(post(BASE + "/validated").contentType(MediaType.TEXT_PLAIN).content("hello"),
                415, ErrorCode.UNSUPPORTED_MEDIA_TYPE));
    }

    // --- Routing -----------------------------------------------------------------------------------------------

    @Test
    void unsupportedHttpMethodReturns405WithAllowHeader() throws Exception {
        assertNoLeaks(problem(delete(BASE + "/get-only"), 405, ErrorCode.METHOD_NOT_ALLOWED)
                .andExpect(header().string("Allow", containsString("GET"))));
    }

    @Test
    void unknownPathReturnsNotFoundProblem() throws Exception {
        assertNoLeaks(problem(get(BASE + "/does-not-exist"), 404, ErrorCode.NOT_FOUND));
    }

    // --- Business exceptions -----------------------------------------------------------------------------------

    @Test
    void notFoundExceptionReturns404WithItsMessage() throws Exception {
        assertNoLeaks(problem(get(BASE + "/items/42"), 404, ErrorCode.NOT_FOUND)
                .andExpect(jsonPath("$.detail").value("Item 42 was not found.")));
    }

    @Test
    void conflictExceptionReturns409WithItsCode(CapturedOutput output) throws Exception {
        assertNoLeaks(problem(post(BASE + "/sold-out"), 409, ErrorCode.SOLD_OUT)
                .andExpect(jsonPath("$.detail").value("This ticket category is sold out.")));
        assertThat(output).doesNotContain("ERROR");
    }

    @Test
    void otherBusinessExceptionUsesStatusOfItsCode() throws Exception {
        assertNoLeaks(problem(post(BASE + "/too-many"), 422, ErrorCode.QUANTITY_LIMIT_EXCEEDED)
                .andExpect(jsonPath("$.detail").value("You can buy at most 4 tickets.")));
    }

    // --- Unexpected exceptions -----------------------------------------------------------------------------

    @Test
    void unexpectedExceptionReturnsGenericProblemAndIsLoggedServerSide(CapturedOutput output) throws Exception {
        assertNoLeaks(problem(get(BASE + "/unexpected"), 500, ErrorCode.INTERNAL_ERROR)
                .andExpect(jsonPath("$.detail").value(GlobalExceptionHandler.INTERNAL_ERROR_DETAIL)));

        assertThat(output).contains("Unexpected error while handling uri=" + BASE + "/unexpected")
                .contains("java.lang.IllegalStateException: " + SENSITIVE)
                .contains("at com.tixrush.tixrush_backend");
    }

    @Test
    void databaseExceptionDoesNotLeakSql() throws Exception {
        assertNoLeaks(problem(get(BASE + "/database"), 500, ErrorCode.INTERNAL_ERROR)
                .andExpect(jsonPath("$.detail").value(GlobalExceptionHandler.INTERNAL_ERROR_DETAIL)));
    }

    // --- Helpers -------------------------------------------------------------------------------------------------

    private ResultActions problem(org.springframework.test.web.servlet.RequestBuilder request, int status,
            ErrorCode code) throws Exception {
        return mockMvc.perform(request)
                .andExpect(status().is(status))
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(status))
                .andExpect(jsonPath("$.title").isNotEmpty())
                .andExpect(jsonPath("$.code").value(code.name()))
                .andExpect(result -> {
                    // T011: every problem response carries the same correlation ID as its response header.
                    String header = result.getResponse().getHeader(CorrelationIdFilter.HEADER);
                    assertThat(header).as("X-Correlation-Id header").isNotBlank();
                    jsonPath("$.correlationId").value(header).match(result);
                });
    }

    /** Fails if the body contains anything that looks like internal detail. */
    private static ResultActions assertNoLeaks(ResultActions result) throws Exception {
        String body = result.andReturn().getResponse().getContentAsString();
        assertThat(body).doesNotContainIgnoringCase("exception")
                .doesNotContainIgnoringCase("select ")
                .doesNotContainIgnoringCase("insert into")
                .doesNotContainIgnoringCase("jdbc")
                .doesNotContainIgnoringCase("password")
                .doesNotContainIgnoringCase("tixrush_db")
                .doesNotContain("at com.")
                .doesNotContain("at org.")
                .doesNotContain("\"trace\"")
                .doesNotContain("tools.jackson")
                .doesNotContain("com.tixrush");
        return result;
    }

    record SampleRequest(@NotBlank String name, @NotBlank @Email String email, @Min(1) @Max(10) int quantity) {
    }

    @RestController
    @RequestMapping(BASE)
    static class ErrorTestController {

        @PostMapping("/validated")
        String validated(@Valid @RequestBody SampleRequest request) {
            return "ok";
        }

        @GetMapping("/paged")
        String paged(@RequestParam("size") @Min(1) @Max(100) int pageSize) {
            return "ok";
        }

        @GetMapping("/items/{id}")
        String item(@PathVariable long id) {
            throw new NotFoundException("Item " + id + " was not found.");
        }

        @PostMapping("/sold-out")
        void soldOut() {
            throw new ConflictException(ErrorCode.SOLD_OUT, "This ticket category is sold out.");
        }

        @PostMapping("/too-many")
        void tooMany() {
            throw new BusinessException(ErrorCode.QUANTITY_LIMIT_EXCEEDED, "You can buy at most 4 tickets.");
        }

        @GetMapping("/unexpected")
        void unexpected() {
            throw new IllegalStateException(SENSITIVE);
        }

        @GetMapping("/database")
        void database() {
            throw new DataIntegrityViolationException("Duplicate entry 'a@b.c' for key 'users.uk_users_email';"
                    + " SQL [insert into users (email, password_hash) values (?, ?)]");
        }

        @GetMapping("/get-only")
        String getOnly() {
            return "ok";
        }
    }
}
