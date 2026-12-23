package com.back.global.security;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.back.global.response.ApiResponse;
import com.back.support.IntegrationTest;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/** 보안 필터 체인 전체를 거쳐 로그인 검사가 동작하는지 본다. 시험용 주소 하나를 따로 띄운다. */
@IntegrationTest
@AutoConfigureMockMvc
@Import(JwtSecurityIntegrationTest.TestApi.class)
class JwtSecurityIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JwtProvider jwtProvider;

    @Test
    @DisplayName("올바른 토큰이면 컨트롤러가 로그인한 사용자 ID를 받는다")
    void validToken() throws Exception {
        mockMvc.perform(get("/api/v1/test/me")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + jwtProvider.createAccessToken(42L)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data").value(42));
    }

    @Test
    @DisplayName("토큰이 없으면 401 LOGIN_REQUIRED")
    void noToken() throws Exception {
        mockMvc.perform(get("/api/v1/test/me"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.code").value("LOGIN_REQUIRED"));
    }

    @Test
    @DisplayName("잘못된 토큰이면 401 INVALID_TOKEN")
    void invalidToken() throws Exception {
        mockMvc.perform(get("/api/v1/test/me").header(HttpHeaders.AUTHORIZATION, "Bearer broken"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.code").value("INVALID_TOKEN"));
    }

    @Test
    @DisplayName("비동기로 응답하는 API도 올바른 토큰이면 200 이다 (비동기 응답은 보안 필터를 한 번 더 지난다)")
    void asyncResponse() throws Exception {
        MvcResult started = mockMvc.perform(get("/api/v1/test/me-async")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + jwtProvider.createAccessToken(42L)))
                .andExpect(request().asyncStarted())
                .andReturn();

        mockMvc.perform(asyncDispatch(started))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data").value(42));
    }

    @Test
    @DisplayName("개발용 토큰 주소는 test 프로필에 없다")
    void devTokenIsLocalOnly() throws Exception {
        mockMvc.perform(post("/api/v1/dev/token")).andExpect(status().isNotFound());
    }

    @TestConfiguration
    @RestController
    static class TestApi {

        @GetMapping("/api/v1/test/me")
        ApiResponse<Long> me(@AuthenticationPrincipal LoginUser loginUser) {
            return ApiResponse.ok(loginUser.id());
        }

        @GetMapping("/api/v1/test/me-async")
        CompletableFuture<ApiResponse<Long>> meAsync(@AuthenticationPrincipal LoginUser loginUser) {
            return CompletableFuture.supplyAsync(() -> ApiResponse.ok(loginUser.id()));
        }
    }
}
