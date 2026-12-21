package com.tixrush.tixrush_backend.shared.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import com.tixrush.tixrush_backend.shared.web.CorrelationIdFilter;
import com.tixrush.tixrush_backend.testsupport.DatabaseCleaner;
import com.tixrush.tixrush_backend.testsupport.MySqlIntegrationTest;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.ApplicationContext;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

/**
 * Default configuration (no {@code api-docs} profile; T020): the OpenAPI document and Swagger UI are neither public nor
 * registered. Uses the normal test context against {@code tixrush_test_db}.
 */
@MySqlIntegrationTest
@AutoConfigureMockMvc
class ApiDocumentationDisabledIT {


    private static final String[] DOC_PATHS = {"/v3/api-docs", "/v3/api-docs/swagger-config", "/swagger-ui.html",
            "/swagger-ui/index.html"};

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ApplicationContext context;

    @Autowired
    private DatabaseCleaner databaseCleaner;

    @Test
    void documentationIsNotPublic() throws Exception {
        for (String path : DOC_PATHS) {
            mockMvc.perform(get(path).header(CorrelationIdFilter.HEADER, "docs-off"))
                    .andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"))
                    .andExpect(jsonPath("$.correlationId").value("docs-off"));
        }
    }

    @Test
    void documentationDoesNotExistEvenForAuthenticatedUsers() throws Exception {
        databaseCleaner.clean();
        mockMvc.perform(post("/api/v1/auth/register").contentType(MediaType.APPLICATION_JSON)
                .content("{\"email\":\"docs@example.com\",\"password\":\"test-only-Passw0rd!\","
                        + "\"displayName\":\"Docs\"}")).andExpect(status().isCreated());
        String login = mockMvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"docs@example.com\",\"password\":\"test-only-Passw0rd!\"}"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        String token = JsonPath.read(login, "$.accessToken");

        for (String path : DOC_PATHS) {
            mockMvc.perform(get(path).header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                    .andExpect(status().isNotFound());
        }
    }

    @Test
    void noOpenApiCustomisationIsLoaded() {
        assertThat(context.getBeanNamesForType(OpenApiConfiguration.class)).isEmpty();
        assertThat(context.getEnvironment().getProperty("springdoc.api-docs.enabled")).isEqualTo("false");
        assertThat(context.getEnvironment().getProperty("springdoc.swagger-ui.enabled")).isEqualTo("false");
    }
}
