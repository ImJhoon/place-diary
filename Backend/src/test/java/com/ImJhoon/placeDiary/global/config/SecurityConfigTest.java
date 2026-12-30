package com.ImJhoon.placeDiary.global.config;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.handler;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestComponent;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.ImJhoon.placeDiary.global.security.AccessTokenService;

@WebMvcTest(SecurityConfigTest.RefreshEndpoint.class)
@Import({SecurityConfig.class, AccessTokenService.class, SecurityConfigTest.RefreshEndpoint.class})
@ActiveProfiles("test")
class SecurityConfigTest {

    private static final String REFRESH_PATH = "/api/v1/auth/refresh";

    private final MockMvc mvc;

    @Autowired
    SecurityConfigTest(MockMvc mvc) {
        this.mvc = mvc;
    }

    @Test
    void refreshPostWithCsrfReachesHandlerWithoutAccessToken() throws Exception {
        mvc.perform(post(REFRESH_PATH).with(csrf().asHeader())).andExpect(status().isNoContent())
                .andExpect(handler().handlerType(RefreshEndpoint.class));
    }

    @Test
    void refreshPostWithoutValidCsrfIsForbidden() throws Exception {
        mvc.perform(post(REFRESH_PATH)).andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("CSRF_INVALID"));
        mvc.perform(post(REFRESH_PATH).with(csrf().asHeader().useInvalidToken())).andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("CSRF_INVALID"));
    }

    @Test
    void refreshGetStillRequiresAuthentication() throws Exception {
        mvc.perform(get(REFRESH_PATH)).andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
    }

    @TestComponent
    @RestController
    static class RefreshEndpoint {

        @PostMapping(REFRESH_PATH)
        @ResponseStatus(HttpStatus.NO_CONTENT)
        void refresh() {
        }
    }
}
