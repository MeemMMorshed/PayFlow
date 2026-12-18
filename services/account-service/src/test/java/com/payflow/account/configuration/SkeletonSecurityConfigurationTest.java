package com.payflow.account.configuration;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import com.payflow.account.auth.AuthService;
import com.payflow.account.accounts.AccountService;
import org.springframework.test.web.servlet.MockMvc;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest
@Import(SecurityConfiguration.class)
class SkeletonSecurityConfigurationTest {

    @MockitoBean
    private JwtDecoder decoder;

    @MockitoBean
    private JwtEncoder encoder;

    @MockitoBean
    private AuthService authService;

    @MockitoBean
    private AccountService accountService;

    @Autowired
    private MockMvc mvc;

    @ParameterizedTest
    @ValueSource(strings = {"/api/v1/payments", "/actuator/env", "/login"})
    void deniesNonProbeRoutesWithoutRedirectsOrSessions(String path) throws Exception {
        mvc.perform(get(path))
                .andExpect(status().isUnauthorized())
                .andExpect(header().doesNotExist("Location"))
                .andExpect(header().doesNotExist("Set-Cookie"));
    }

    @Test
    void accountRouteRequiresAuthentication() throws Exception {
        mvc.perform(get("/api/v1/accounts"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void doesNotPermitWritesToPublicHealthPath() throws Exception {
        mvc.perform(post("/actuator/health"))
                .andExpect(status().isUnauthorized());
    }
}
