package com.back.global.security;

import static org.assertj.core.api.Assertions.assertThat;

import com.back.global.exception.ErrorCode;
import java.time.Duration;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;

class JwtAuthenticationFilterTest {

    private final JwtProvider provider =
            new JwtProvider(new JwtProperties("unit-test-jwt-secret-0123456789abcdef", Duration.ofMinutes(30)));
    private final JwtAuthenticationFilter filter = new JwtAuthenticationFilter(provider);

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    @Test
    @DisplayName("올바른 토큰이면 로그인한 사용자를 정한다")
    void validToken() throws Exception {
        MockHttpServletRequest request = requestWith("Bearer " + provider.createAccessToken(7L));
        Authentication[] seen = new Authentication[1];

        filter.doFilter(
                request,
                new MockHttpServletResponse(),
                (req, res) -> seen[0] = SecurityContextHolder.getContext().getAuthentication());

        assertThat(seen[0]).isNotNull();
        assertThat(seen[0].getPrincipal()).isEqualTo(new LoginUser(7L));
        assertThat(request.getAttribute(JwtAuthenticationFilter.AUTH_ERROR_ATTRIBUTE))
                .isNull();
    }

    @Test
    @DisplayName("헤더가 없으면 로그인하지 않은 요청으로 그냥 넘긴다")
    void noHeader() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest();
        MockFilterChain chain = new MockFilterChain();

        filter.doFilter(request, new MockHttpServletResponse(), chain);

        assertThat(chain.getRequest()).isNotNull();
        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
        assertThat(request.getAttribute(JwtAuthenticationFilter.AUTH_ERROR_ATTRIBUTE))
                .isNull();
    }

    @Test
    @DisplayName("잘못된 토큰이면 이유를 요청에 적고 로그인하지 않은 요청으로 넘긴다")
    void invalidToken() throws Exception {
        MockHttpServletRequest request = requestWith("Bearer broken");
        MockFilterChain chain = new MockFilterChain();

        filter.doFilter(request, new MockHttpServletResponse(), chain);

        assertThat(chain.getRequest()).isNotNull();
        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
        assertThat(request.getAttribute(JwtAuthenticationFilter.AUTH_ERROR_ATTRIBUTE))
                .isEqualTo(ErrorCode.INVALID_TOKEN);
    }

    @Test
    @DisplayName("Bearer 가 아닌 헤더는 토큰으로 보지 않는다")
    void notBearer() throws Exception {
        MockHttpServletRequest request = requestWith("Basic abc");

        filter.doFilter(request, new MockHttpServletResponse(), new MockFilterChain());

        assertThat(request.getAttribute(JwtAuthenticationFilter.AUTH_ERROR_ATTRIBUTE))
                .isNull();
    }

    private static MockHttpServletRequest requestWith(String authorization) {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("Authorization", authorization);
        return request;
    }
}
