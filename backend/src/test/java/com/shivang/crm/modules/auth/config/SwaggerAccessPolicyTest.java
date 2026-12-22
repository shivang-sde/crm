package com.shivang.crm.modules.auth.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springdoc.core.configuration.SpringDocConfiguration;
import org.springdoc.core.properties.SpringDocConfigProperties;
import org.springdoc.core.properties.SwaggerUiConfigProperties;
import org.springdoc.core.properties.SwaggerUiOAuthProperties;
import org.springdoc.webmvc.core.configuration.MultipleOpenApiSupportConfiguration;
import org.springdoc.webmvc.core.configuration.SpringDocWebMvcConfiguration;
import org.springdoc.webmvc.ui.SwaggerConfig;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import com.shivang.crm.modules.auth.security.JwtAuthenticationFilter;
import com.shivang.crm.modules.auth.security.JwtService;
import com.shivang.crm.modules.auth.security.RestAuthenticationEntryPoint;
import com.shivang.crm.modules.auth.security.TenantContext;
import com.shivang.crm.modules.auth.security.TenantResolutionFilter;
import com.shivang.crm.modules.auth.security.TokenBlacklistService;
import com.shivang.crm.modules.commercial.security.CommercialIntegrationAuthFilter;
import com.shivang.crm.modules.commercial.service.CommercialApiKeyService;
import com.shivang.crm.modules.rbac.service.PermissionEvaluatorService;

import tools.jackson.databind.ObjectMapper;

/**
 * Verifies that Swagger UI and the OpenAPI JSON are served under the intended
 * public documentation policy, while normal API routes stay protected.
 */
@WebMvcTest(controllers = SwaggerProbeController.class)
@ImportAutoConfiguration({
    SpringDocConfiguration.class,
    SpringDocConfigProperties.class,
    SpringDocWebMvcConfiguration.class,
    MultipleOpenApiSupportConfiguration.class,
    SwaggerConfig.class,
    SwaggerUiConfigProperties.class,
    SwaggerUiOAuthProperties.class
})
@Import({
    SecurityConfig.class,
    JwtAuthenticationFilter.class,
    TenantResolutionFilter.class,
    CommercialIntegrationAuthFilter.class,
    RestAuthenticationEntryPoint.class,
    SwaggerAccessPolicyTest.CorsTestConfig.class
})
class SwaggerAccessPolicyTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private JwtService jwtService;

    @MockitoBean
    private TokenBlacklistService tokenBlacklistService;

    @MockitoBean
    private TenantContext tenantContext;

    @MockitoBean
    private CommercialApiKeyService commercialApiKeyService;

    @MockitoBean
    private UserDetailsService userDetailsService;

    @MockitoBean
    private PermissionEvaluatorService permissionEvaluatorService;

    @Test
    void openApiJsonIsPublicAndGenerated() throws Exception {
        String body = mockMvc.perform(get("/v3/api-docs"))
            .andExpect(status().isOk())
            .andReturn()
            .getResponse()
            .getContentAsString();

        assertThat(body).contains("\"openapi\"");
        assertThat(body).contains("/api/v1/probe");
    }

    @Test
    void swaggerUiIndexIsPublic() throws Exception {
        String body = mockMvc.perform(get("/swagger-ui/index.html"))
            .andExpect(status().isOk())
            .andReturn()
            .getResponse()
            .getContentAsString();

        assertThat(body.toLowerCase()).contains("swagger");
    }

    @Test
    void swaggerUiRedirectIsPublic() throws Exception {
        int status = mockMvc.perform(get("/swagger-ui.html"))
            .andReturn()
            .getResponse()
            .getStatus();
        assertThat(status).isIn(200, 302, 303);
    }

    @Test
    void protectedApiRouteStillRequiresAuthentication() throws Exception {
        int status = mockMvc.perform(get("/api/v1/probe"))
            .andReturn()
            .getResponse()
            .getStatus();
        assertThat(status).isIn(401, 403);
    }

    @TestConfiguration
    static class CorsTestConfig {
        @Bean
        CorsProperties corsProperties() {
            CorsProperties properties = new CorsProperties();
            properties.setAllowedOrigins(List.of("http://localhost:3000"));
            return properties;
        }
    }
}
