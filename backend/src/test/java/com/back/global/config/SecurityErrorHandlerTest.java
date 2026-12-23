package com.back.global.config;

import static org.assertj.core.api.Assertions.assertThat;

import com.back.global.exception.ErrorCode;
import com.back.global.security.JwtAuthenticationFilter;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.InsufficientAuthenticationException;
import tools.jackson.databind.json.JsonMapper;

class SecurityErrorHandlerTest {

    private final SecurityErrorHandler handler =
            new SecurityErrorHandler(JsonMapper.builder().build());

    @Test
    @DisplayName("로그인하지 않은 요청에는 401 과 공통 에러 응답을 쓴다")
    void unauthorized() throws Exception {
        MockHttpServletResponse response = new MockHttpServletResponse();

        handler.commence(new MockHttpServletRequest(), response, new InsufficientAuthenticationException("no"));

        assertThat(response.getStatus()).isEqualTo(401);
        assertThat(response.getContentType()).startsWith("application/json");
        assertThat(response.getContentAsString()).contains("\"success\":false", "\"code\":\"LOGIN_REQUIRED\"");
    }

    @Test
    @DisplayName("토큰 검사에 실패한 이유가 요청에 적혀 있으면 그 코드로 401 을 쓴다")
    void unauthorizedWithTokenError() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setAttribute(JwtAuthenticationFilter.AUTH_ERROR_ATTRIBUTE, ErrorCode.TOKEN_EXPIRED);
        MockHttpServletResponse response = new MockHttpServletResponse();

        handler.commence(request, response, new InsufficientAuthenticationException("no"));

        assertThat(response.getStatus()).isEqualTo(401);
        assertThat(response.getContentAsString()).contains("\"code\":\"TOKEN_EXPIRED\"");
    }

    @Test
    @DisplayName("권한이 없는 요청에는 403 과 공통 에러 응답을 쓴다")
    void forbidden() throws Exception {
        MockHttpServletResponse response = new MockHttpServletResponse();

        handler.handle(new MockHttpServletRequest(), response, new AccessDeniedException("no"));

        assertThat(response.getStatus()).isEqualTo(403);
        assertThat(response.getContentType()).startsWith("application/json");
        assertThat(response.getContentAsString()).contains("\"success\":false", "\"code\":\"COMMON_403\"");
    }
}
