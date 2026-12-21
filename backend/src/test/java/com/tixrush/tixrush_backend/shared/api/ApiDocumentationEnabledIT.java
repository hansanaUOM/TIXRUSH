package com.tixrush.tixrush_backend.shared.api;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;
import java.util.Map;

import com.jayway.jsonpath.DocumentContext;
import com.jayway.jsonpath.JsonPath;
import com.tixrush.tixrush_backend.TixrushBackendApplication;
import com.tixrush.tixrush_backend.shared.web.CorrelationIdFilter;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;

/**
 * OpenAPI document and Swagger UI with documentation <b>enabled</b> (T020). The whole application is started
 * separately with the profiles {@code test} and {@code api-docs} (the real local switch; database
 * {@code tixrush_test_db}) on a random port and called over real HTTP, so the cached default test context is never
 * affected. The disabled default is tested in {@link ApiDocumentationDisabledIT}.
 */
class ApiDocumentationEnabledIT {

    private static final HttpClient HTTP = HttpClient.newBuilder()
            .followRedirects(HttpClient.Redirect.NEVER).build();


    private static ConfigurableApplicationContext application;
    private static String baseUrl;

    @BeforeAll
    static void start() {
        application = new SpringApplicationBuilder(TixrushBackendApplication.class)
                .profiles("test", "api-docs")
                .run("--server.port=0", "--spring.main.banner-mode=off");
        baseUrl = "http://localhost:" + application.getEnvironment().getRequiredProperty("local.server.port");
    }

    @AfterAll
    static void stop() {
        if (application != null) {
            application.close();
        }
    }

    private static HttpResponse<String> send(String method, String path) throws Exception {
        HttpRequest request = HttpRequest.newBuilder(URI.create(baseUrl + path))
                .method(method, HttpRequest.BodyPublishers.noBody())
                .header(CorrelationIdFilter.HEADER, "docs-it").build();
        return HTTP.send(request, HttpResponse.BodyHandlers.ofString());
    }

    private static DocumentContext apiDocs() throws Exception {
        HttpResponse<String> response = send("GET", "/v3/api-docs");
        assertThat(response.statusCode()).isEqualTo(200);
        return JsonPath.parse(response.body());
    }

    @Test
    void apiDocsAreValidJsonWithTheTixrushMetadata() throws Exception {
        HttpResponse<String> response = send("GET", "/v3/api-docs");

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.headers().firstValue(HttpHeaders.CONTENT_TYPE)).hasValueSatisfying(
                type -> assertThat(type).startsWith(MediaType.APPLICATION_JSON_VALUE));
        DocumentContext doc = JsonPath.parse(response.body());
        assertThat(doc.read("$.openapi", String.class)).startsWith("3.");
        assertThat(doc.read("$.info.title", String.class)).isEqualTo("TixRush API");
        assertThat(doc.read("$.info.version", String.class)).isEqualTo("v1");
        assertThat(doc.read("$.info.description", String.class)).contains("ticketing").contains("Authorize");
    }

    @Test
    void declaresTheHttpBearerJwtSchemeAsTheDefaultRequirement() throws Exception {
        DocumentContext doc = apiDocs();

        Map<String, Object> scheme = doc.read("$.components.securitySchemes.bearerAuth");
        assertThat(scheme).containsEntry("type", "http").containsEntry("scheme", "bearer")
                .containsEntry("bearerFormat", "JWT");
        assertThat(doc.read("$.components.securitySchemes", Map.class)).containsOnlyKeys("bearerAuth");
        List<Map<String, Object>> global = doc.read("$.security");
        assertThat(global).containsExactly(Map.of("bearerAuth", List.of()));
    }

    @Test
    void listsTheExistingEndpointsWithTheirAuthenticationRequirements() throws Exception {
        DocumentContext doc = apiDocs();
        Map<String, Object> paths = doc.read("$.paths");

        assertThat(paths).containsKeys("/api/v1/auth/register", "/api/v1/auth/login", "/api/v1/users/me",
                "/api/v1/admin/users", "/api/v1/admin/users/{id}/role", "/api/v1/admin/users/{id}/suspend",
                "/api/v1/admin/users/{id}/reactivate");
        // Only the REST API: no Actuator, error or test-only paths.
        assertThat(paths.keySet()).allMatch(path -> path.startsWith("/api/v1/"));
        // Registration and login need no token; protected operations inherit the bearer requirement.
        assertThat(doc.read("$.paths['/api/v1/auth/register'].post.security", List.class)).isEmpty();
        assertThat(doc.read("$.paths['/api/v1/auth/login'].post.security", List.class)).isEmpty();
        assertThat(doc.read("$.paths['/api/v1/users/me'].get", Map.class)).doesNotContainKey("security");
        assertThat(doc.read("$.paths['/api/v1/admin/users'].get", Map.class)).doesNotContainKey("security");
        // The documented contracts are the real ones.
        Map<String, Object> loginRequest = doc.read("$.components.schemas.LoginRequest.properties");
        assertThat(loginRequest).containsOnlyKeys("email", "password");
        Map<String, Object> userResponse = doc.read("$.components.schemas.UserResponse.properties");
        assertThat(userResponse).containsOnlyKeys("id", "email", "displayName", "role", "status", "createdAt");
        assertThat(doc.jsonString()).doesNotContain("passwordHash").doesNotContain("tixrush.jwt");
    }

    @Test
    void swaggerUiIsServed() throws Exception {
        HttpResponse<String> redirect = send("GET", "/swagger-ui.html");
        assertThat(redirect.statusCode()).isEqualTo(302);
        assertThat(redirect.headers().firstValue(HttpHeaders.LOCATION)).hasValueSatisfying(
                location -> assertThat(location).endsWith("/swagger-ui/index.html"));

        HttpResponse<String> page = send("GET", "/swagger-ui/index.html");
        assertThat(page.statusCode()).isEqualTo(200);
        assertThat(page.headers().firstValue(HttpHeaders.CONTENT_TYPE)).hasValueSatisfying(
                type -> assertThat(type).startsWith(MediaType.TEXT_HTML_VALUE));
        assertThat(page.body()).contains("swagger-ui");

        HttpResponse<String> config = send("GET", "/v3/api-docs/swagger-config");
        assertThat(config.statusCode()).isEqualTo(200);
        DocumentContext uiConfig = JsonPath.parse(config.body());
        assertThat(uiConfig.read("$.url", String.class)).isEqualTo("/v3/api-docs");
        assertThat(uiConfig.read("$.validatorUrl", String.class)).isEqualTo("none");
        assertThat(uiConfig.read("$.persistAuthorization", Boolean.class)).isFalse();
    }

    @Test
    void applicationEndpointsKeepTheirSecurity() throws Exception {
        for (String path : new String[] {"/api/v1/users/me", "/api/v1/admin/users", "/api/v1/organiser/events",
                "/actuator/info", "/api/v1/does-not-exist"}) {
            HttpResponse<String> response = send("GET", path);
            assertThat(response.statusCode()).as(path).isEqualTo(401);
            assertThat(JsonPath.parse(response.body()).read("$.code", String.class)).isEqualTo("UNAUTHENTICATED");
            assertThat(JsonPath.parse(response.body()).read("$.correlationId", String.class)).isEqualTo("docs-it");
        }
        // Only GET is opened on the documentation paths.
        assertThat(send("POST", "/v3/api-docs").statusCode()).isEqualTo(401);
        assertThat(send("GET", "/actuator/health").statusCode()).isEqualTo(200);
    }
}
