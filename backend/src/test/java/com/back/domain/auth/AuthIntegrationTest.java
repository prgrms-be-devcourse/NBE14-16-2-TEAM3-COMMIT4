package com.back.domain.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.back.domain.auth.controller.RefreshTokenCookie;
import com.back.domain.auth.repository.RefreshTokenRepository;
import com.back.domain.user.entity.User;
import com.back.domain.user.repository.UserRepository;
import com.back.global.security.JwtProvider;
import com.back.support.IntegrationTest;
import com.jayway.jsonpath.JsonPath;
import jakarta.servlet.http.Cookie;
import java.time.Duration;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.RequestBuilder;
import org.springframework.transaction.annotation.Transactional;

/** 로그인, 토큰 다시 받기, 로그아웃 (명세 1-3, 1-4, 1-5)을 보안 필터부터 Redis 까지 거쳐 확인한다. */
@IntegrationTest
@AutoConfigureMockMvc
@Transactional
class AuthIntegrationTest {

    private static final String EMAIL = "jiwon@example.com";
    private static final String PASSWORD = "Abcd123!";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Autowired
    private JwtProvider jwtProvider;

    @Autowired
    private RefreshTokenRepository refreshTokenRepository;

    private User user;

    @BeforeEach
    void setUp() {
        user = userRepository.save(User.withPassword(EMAIL, "지원", passwordEncoder.encode(PASSWORD)));
    }

    @Test
    @DisplayName("로그인하면 Access 토큰과 회원 정보를 주고, Refresh 토큰은 HttpOnly 쿠키로 준다")
    void login() throws Exception {
        MvcResult result = mockMvc.perform(login(EMAIL, PASSWORD))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.user.id").value(user.getId()))
                .andExpect(jsonPath("$.data.user.email").value(EMAIL))
                .andExpect(jsonPath("$.data.user.nickname").value("지원"))
                .andExpect(jsonPath("$.data.user.careerProfileFilled").value(false))
                .andReturn();

        String accessToken = JsonPath.read(result.getResponse().getContentAsString(), "$.data.accessToken");
        assertThat(jwtProvider.parseAccessToken(accessToken)).isEqualTo(user.getId());

        String setCookie = result.getResponse().getHeader(HttpHeaders.SET_COOKIE);
        assertThat(setCookie)
                .startsWith(RefreshTokenCookie.NAME + "=")
                .contains("HttpOnly", "Secure", "SameSite=Lax", "Path=/api/v1/auth", "Max-Age=1209600");
    }

    @Test
    @DisplayName("이메일은 앞뒤 공백과 대소문자를 가리지 않는다")
    void loginWithDifferentCase() throws Exception {
        mockMvc.perform(login("  Jiwon@Example.COM ", PASSWORD)).andExpect(status().isOk());
    }

    @Test
    @DisplayName("비밀번호가 틀리면 401 INVALID_CREDENTIALS")
    void wrongPassword() throws Exception {
        mockMvc.perform(login(EMAIL, "Wrong123!"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.code").value("INVALID_CREDENTIALS"));
    }

    @Test
    @DisplayName("없는 이메일도 같은 401 INVALID_CREDENTIALS")
    void unknownEmail() throws Exception {
        mockMvc.perform(login("nobody@example.com", PASSWORD))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.code").value("INVALID_CREDENTIALS"));
    }

    @Test
    @DisplayName("소셜로 가입한 계정은 401 SOCIAL_ACCOUNT")
    void socialAccount() throws Exception {
        userRepository.save(User.social("social@example.com", "소셜"));

        mockMvc.perform(login("social@example.com", PASSWORD))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.code").value("SOCIAL_ACCOUNT"));
    }

    @Test
    @DisplayName("이메일이나 비밀번호를 비우면 400")
    void blankInput() throws Exception {
        mockMvc.perform(login("", ""))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("VALIDATION_FAILED"));
    }

    @Test
    @DisplayName("Refresh 토큰으로 새 Access 토큰과 새 Refresh 토큰을 받는다")
    void refreshRotates() throws Exception {
        Cookie first = loginAndGetCookie();

        MvcResult refreshed = mockMvc.perform(post("/api/v1/auth/token/refresh").cookie(first))
                .andExpect(status().isOk())
                .andReturn();
        String accessToken = JsonPath.read(refreshed.getResponse().getContentAsString(), "$.data.accessToken");
        assertThat(jwtProvider.parseAccessToken(accessToken)).isEqualTo(user.getId());

        Cookie second = refreshed.getResponse().getCookie(RefreshTokenCookie.NAME);
        assertThat(second).isNotNull();
        assertThat(second.getValue()).isNotEqualTo(first.getValue());
        mockMvc.perform(post("/api/v1/auth/token/refresh").cookie(second)).andExpect(status().isOk());
    }

    @Test
    @DisplayName("다른 탭이 방금 쓴 Refresh 토큰도 잠깐은 받아 준다")
    void refreshReuseWithinGrace() throws Exception {
        Cookie shared = loginAndGetCookie();

        mockMvc.perform(post("/api/v1/auth/token/refresh").cookie(shared)).andExpect(status().isOk());
        mockMvc.perform(post("/api/v1/auth/token/refresh").cookie(shared)).andExpect(status().isOk());
    }

    @Test
    @DisplayName("쿠키 없이 토큰 다시 받기를 부르면 401 INVALID_REFRESH_TOKEN")
    void refreshWithoutCookie() throws Exception {
        mockMvc.perform(post("/api/v1/auth/token/refresh"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.code").value("INVALID_REFRESH_TOKEN"));
    }

    @Test
    @DisplayName("로그아웃하면 204, 쿠키를 지우고 그 Refresh 토큰은 무효가 된다")
    void logout() throws Exception {
        Cookie cookie = loginAndGetCookie();

        MvcResult result = mockMvc.perform(post("/api/v1/auth/logout")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + jwtProvider.createAccessToken(user.getId()))
                        .cookie(cookie))
                .andExpect(status().isNoContent())
                .andReturn();
        assertThat(result.getResponse().getHeader(HttpHeaders.SET_COOKIE))
                .startsWith(RefreshTokenCookie.NAME + "=;")
                .contains("Max-Age=0");

        mockMvc.perform(post("/api/v1/auth/token/refresh").cookie(cookie))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.code").value("INVALID_REFRESH_TOKEN"));
    }

    @Test
    @DisplayName("Access 토큰이 만료되거나 잘못돼도 쿠키만으로 로그아웃된다")
    void logoutWithoutValidAccessToken() throws Exception {
        Cookie cookie = loginAndGetCookie();

        mockMvc.perform(post("/api/v1/auth/logout")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer expired-or-broken")
                        .cookie(cookie))
                .andExpect(status().isNoContent());

        mockMvc.perform(post("/api/v1/auth/token/refresh").cookie(cookie))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.code").value("INVALID_REFRESH_TOKEN"));
    }

    @Test
    @DisplayName("쿠키 없이 로그아웃해도 204")
    void logoutWithoutCookie() throws Exception {
        mockMvc.perform(post("/api/v1/auth/logout")).andExpect(status().isNoContent());
    }

    @Test
    @DisplayName("한 사용자의 Refresh 토큰을 모두 지울 수 있다")
    void deleteAllByUserId() {
        refreshTokenRepository.save("token-a", 777L, "", Duration.ofMinutes(5));
        refreshTokenRepository.save("token-b", 777L, "", Duration.ofMinutes(5));
        refreshTokenRepository.save("token-c", 778L, "", Duration.ofMinutes(5));

        refreshTokenRepository.deleteAllByUserId(777L);

        assertThat(refreshTokenRepository.consume("token-a")).isEmpty();
        assertThat(refreshTokenRepository.consume("token-b")).isEmpty();
        assertThat(refreshTokenRepository.consume("token-c")).contains(778L);
    }

    private Cookie loginAndGetCookie() throws Exception {
        Cookie cookie = mockMvc.perform(login(EMAIL, PASSWORD))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getCookie(RefreshTokenCookie.NAME);
        assertThat(cookie).isNotNull();
        return cookie;
    }

    private static RequestBuilder login(String email, String password) {
        return post("/api/v1/auth/login")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"email": "%s", "password": "%s"}
                        """.formatted(email, password));
    }
}
