package com.tixrush.tixrush_backend.shared.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.tixrush.tixrush_backend.shared.web.CorrelationIdFilter;
import com.tixrush.tixrush_backend.testsupport.MySqlIntegrationTest;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.security.autoconfigure.web.servlet.SecurityFilterProperties;
import org.springframework.boot.web.servlet.DelegatingFilterProxyRegistrationBean;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.ApplicationContext;
import org.springframework.http.MediaType;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.crypto.password.DelegatingPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.test.web.servlet.MockMvc;

/**
 * The security baseline in the complete application context (real MySQL test database, Actuator, every auto
 * configuration): the context starts without bean conflicts, health is public, protected paths answer 401
 * ProblemDetails, the correlation filter runs before the security filter chain, and no default user exists.
 */
@MySqlIntegrationTest
@AutoConfigureMockMvc
class SecurityBaselineIT {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ApplicationContext context;

    @Test
    void healthIsPublic() throws Exception {
        mockMvc.perform(get("/actuator/health").header(CorrelationIdFilter.HEADER, "it-health"))
                .andExpect(status().isOk())
                .andExpect(header().string(CorrelationIdFilter.HEADER, "it-health"))
                .andExpect(jsonPath("$.status").value("UP"));
    }

    @Test
    void otherActuatorEndpointsRequireAuthentication() throws Exception {
        mockMvc.perform(get("/actuator/info"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
        mockMvc.perform(get("/actuator"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void protectedApiPathAnswers401ProblemWithTheRequestsCorrelationId() throws Exception {
        mockMvc.perform(get("/api/v1/users/me").header(CorrelationIdFilter.HEADER, "it-401"))
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(header().string(CorrelationIdFilter.HEADER, "it-401"))
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"))
                .andExpect(jsonPath("$.correlationId").value("it-401"));
    }

    @Test
    void correlationFilterIsRegisteredOnceAndRunsBeforeTheSecurityFilterChain() {
        assertThat(context.getBeansOfType(CorrelationIdFilter.class)).hasSize(1);

        DelegatingFilterProxyRegistrationBean security = context.getBean(DelegatingFilterProxyRegistrationBean.class);
        assertThat(security.getOrder()).isEqualTo(SecurityFilterProperties.DEFAULT_FILTER_ORDER);
        assertThat(CorrelationIdFilter.ORDER).isLessThan(security.getOrder());
    }

    @Test
    void exactlyOneSecurityFilterChainAndNoGeneratedDefaultUser() {
        assertThat(context.getBeansOfType(SecurityFilterChain.class)).containsOnlyKeys("apiSecurityFilterChain");
        assertThat(context.getBeanNamesForType(UserDetailsService.class)).isEmpty();
        assertThat(context.getBean(PasswordEncoder.class)).isInstanceOf(DelegatingPasswordEncoder.class);
    }
}
