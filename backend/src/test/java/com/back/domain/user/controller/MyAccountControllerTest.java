package com.back.domain.user.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.endsWith;
import static org.hamcrest.Matchers.everyItem;
import static org.hamcrest.Matchers.is;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.back.domain.auth.controller.RefreshTokenCookie;
import com.back.domain.auth.repository.PasswordResetTokenRepository;
import com.back.domain.user.entity.User;
import com.back.domain.user.repository.UserRepository;
import com.back.global.security.JwtProvider;
import com.back.support.IntegrationTest;
import jakarta.persistence.EntityManager;
import jakarta.servlet.http.Cookie;
import java.time.Duration;
import java.time.LocalDateTime;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.annotation.Transactional;

/** 내 계정 보기와 바꾸기 (명세 1-10, 1-11, 1-12). */
@IntegrationTest
@AutoConfigureMockMvc
@Transactional
class MyAccountControllerTest {

    private static final String EMAIL = "me@example.com";
    private static final String PASSWORD = "Abcd123!";
    private static final String NEW_PASSWORD = "Newpw123!";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Autowired
    private JwtProvider jwtProvider;

    @Autowired
    private PasswordResetTokenRepository passwordResetTokenRepository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private EntityManager em;

    private User user;

    @BeforeEach
    void setUp() {
        user = User.withPassword(EMAIL, "지원", passwordEncoder.encode(PASSWORD));
        user.verifyEmail(LocalDateTime.of(2026, 12, 1, 10, 0));
        userRepository.saveAndFlush(user);
    }

    @Test
    @DisplayName("내 계정을 본다. 비밀번호 해시는 나가지 않는다")
    void getMyAccount() throws Exception {
        MvcResult result = getMe(user)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.id").value(user.getId()))
                .andExpect(jsonPath("$.data.email").value(EMAIL))
                .andExpect(jsonPath("$.data.nickname").value("지원"))
                .andExpect(jsonPath("$.data.emailVerified").value(true))
                .andExpect(jsonPath("$.data.phoneNumber").isEmpty())
                .andExpect(jsonPath("$.data.phoneVerified").value(false))
                .andExpect(jsonPath("$.data.socialProvider").isEmpty())
                .andExpect(jsonPath("$.data.hasPassword").value(true))
                .andExpect(jsonPath("$.data.theme").value("LIGHT"))
                .andExpect(jsonPath("$.data.aiConsented").value(false))
                .andExpect(jsonPath("$.data.careerProfileFilled").value(false))
                .andExpect(jsonPath("$.data.createdAt").value(endsWith("+09:00")))
                .andReturn();

        assertThat(result.getResponse().getContentAsString()).doesNotContain("bcrypt", "passwordHash");
    }

    @Test
    @DisplayName("인증한 휴대폰 번호는 하이픈을 넣어 준다")
    void phone() throws Exception {
        jdbcTemplate.update(
                "update users set phone_number = '01012345678', phone_verified_at = now(6), ai_consent_at = now(6)"
                        + " where id = ?",
                user.getId());
        em.clear();

        getMe(user)
                .andExpect(jsonPath("$.data.phoneNumber").value("010-1234-5678"))
                .andExpect(jsonPath("$.data.phoneVerified").value(true))
                .andExpect(jsonPath("$.data.aiConsented").value(true));
    }

    @Test
    @DisplayName("관심 직무, 연차, 스킬을 모두 넣었으면 careerProfileFilled 가 true 다")
    void careerProfileFilled() throws Exception {
        jdbcTemplate.update("insert into career_profiles (user_id, career_years) values (?, 0)", user.getId());
        jdbcTemplate.update(
                "insert into career_profile_job_categories (user_id, job_category) values (?, 'BACKEND')",
                user.getId());
        getMe(user).andExpect(jsonPath("$.data.careerProfileFilled").value(false));

        jdbcTemplate.update(
                "insert into career_profile_skills (user_id, skill_id) select ?, min(id) from skills", user.getId());
        getMe(user).andExpect(jsonPath("$.data.careerProfileFilled").value(true));
    }

    @Test
    @DisplayName("소셜로 가입했으면 어느 소셜인지와 비밀번호가 없다는 것을 준다")
    void social() throws Exception {
        User social = socialUser();

        getMe(social)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.socialProvider").value("KAKAO"))
                .andExpect(jsonPath("$.data.hasPassword").value(false));
    }

    @Test
    @DisplayName("로그인하지 않으면 세 API 모두 401 LOGIN_REQUIRED")
    void loginRequired() throws Exception {
        for (var request : new MockHttpServletRequestBuilder[] {
            get("/api/v1/users/me"), patch("/api/v1/users/me"), patch("/api/v1/users/me/password")
        }) {
            mockMvc.perform(request.contentType(MediaType.APPLICATION_JSON).content("{}"))
                    .andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.error.code").value("LOGIN_REQUIRED"));
        }
    }

    @Test
    @DisplayName("토큰은 맞지만 회원이 없으면(탈퇴) 401 INVALID_TOKEN")
    void withdrawnUser() throws Exception {
        mockMvc.perform(get("/api/v1/users/me").header(HttpHeaders.AUTHORIZATION, bearer(9_999_999L)))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.code").value("INVALID_TOKEN"));
    }

    @Test
    @DisplayName("닉네임과 화면 설정을 바꾸면 응답과 내 계정 보기에 바로 나온다")
    void update() throws Exception {
        patchMe("""
                {"nickname": "지원2", "theme": "DARK"}
                """)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.nickname").value("지원2"))
                .andExpect(jsonPath("$.data.theme").value("DARK"));
        flushAndClear();

        getMe(user)
                .andExpect(jsonPath("$.data.nickname").value("지원2"))
                .andExpect(jsonPath("$.data.theme").value("DARK"));
    }

    @Test
    @DisplayName("보낸 칸만 바꾼다. 아무것도 보내지 않으면 그대로다")
    void updatePartially() throws Exception {
        patchMe("{\"theme\": \"DARK\"}").andExpect(status().isOk());
        patchMe("{\"nickname\": \"새이름\"}").andExpect(status().isOk());
        patchMe("{}").andExpect(status().isOk());
        flushAndClear();

        getMe(user)
                .andExpect(jsonPath("$.data.nickname").value("새이름"))
                .andExpect(jsonPath("$.data.theme").value("DARK"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "지 원", "열세글자가넘는닉네임이에요요", "지원\\u200B"})
    @DisplayName("닉네임이 가입 규칙에 맞지 않으면 400 VALIDATION_FAILED, 바뀌지 않는다")
    void invalidNickname(String nickname) throws Exception {
        patchMe("{\"nickname\": \"%s\", \"theme\": \"DARK\"}".formatted(nickname))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.error.fieldErrors[*].field").value(everyItem(is("nickname"))));
        flushAndClear();

        getMe(user)
                .andExpect(jsonPath("$.data.nickname").value("지원"))
                .andExpect(jsonPath("$.data.theme").value("LIGHT"));
    }

    @Test
    @DisplayName("없는 화면 설정이면 400 VALIDATION_FAILED")
    void invalidTheme() throws Exception {
        patchMe("{\"theme\": \"BLUE\"}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("VALIDATION_FAILED"));
    }

    @Test
    @DisplayName("비밀번호를 바꾸면 204, 새 비밀번호로만 로그인된다. 다른 기기는 로그아웃되고 지금 기기는 새 쿠키로 이어진다")
    void changePassword() throws Exception {
        Cookie otherDevice = login(PASSWORD)
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getCookie(RefreshTokenCookie.NAME);

        Cookie thisDevice = changePassword(user, PASSWORD, NEW_PASSWORD, NEW_PASSWORD)
                .andExpect(status().isNoContent())
                .andReturn()
                .getResponse()
                .getCookie(RefreshTokenCookie.NAME);

        login(PASSWORD).andExpect(status().isUnauthorized());
        login(NEW_PASSWORD).andExpect(status().isOk());
        refresh(otherDevice).andExpect(status().isUnauthorized());
        refresh(thisDevice).andExpect(status().isOk());
    }

    @Test
    @DisplayName("재설정 메일을 받은 뒤 비밀번호를 바꾸면, 그 링크로는 바꿀 수 없다. 400 INVALID_RESET_TOKEN")
    void changePasswordInvalidatesResetLink() throws Exception {
        String token = receiveResetLink();
        changePassword(user, PASSWORD, NEW_PASSWORD, NEW_PASSWORD).andExpect(status().isNoContent());

        confirmReset(token)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("INVALID_RESET_TOKEN"));
        login(NEW_PASSWORD).andExpect(status().isOk());
    }

    @Test
    @DisplayName("비밀번호 바꾸기에 실패하면 받아 둔 재설정 링크는 그대로 쓸 수 있다")
    void failedChangeKeepsResetLink() throws Exception {
        String token = receiveResetLink();
        changePassword(user, "Wrong123!", NEW_PASSWORD, NEW_PASSWORD).andExpect(status().isBadRequest());

        confirmReset(token).andExpect(status().isNoContent());
    }

    @Test
    @DisplayName("현재 비밀번호가 틀리면 400 WRONG_CURRENT_PASSWORD, 바뀌지 않고 로그아웃도 되지 않는다")
    void wrongCurrentPassword() throws Exception {
        Cookie device = login(PASSWORD).andReturn().getResponse().getCookie(RefreshTokenCookie.NAME);

        for (String wrong : new String[] {"Wrong123!", "가".repeat(100)}) {
            changePassword(user, wrong, NEW_PASSWORD, NEW_PASSWORD)
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error.code").value("WRONG_CURRENT_PASSWORD"));
        }

        login(PASSWORD).andExpect(status().isOk());
        refresh(device).andExpect(status().isOk());
    }

    @Test
    @DisplayName("새 비밀번호와 확인이 다르면 400 PASSWORD_MISMATCH")
    void passwordMismatch() throws Exception {
        changePassword(user, PASSWORD, NEW_PASSWORD, "Newpw123?")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("PASSWORD_MISMATCH"));
        login(PASSWORD).andExpect(status().isOk());
    }

    @Test
    @DisplayName("새 비밀번호가 가입 규칙에 맞지 않거나 72바이트를 넘으면 400 VALIDATION_FAILED")
    void weakPassword() throws Exception {
        for (String weak : new String[] {"abcd1234", "Aa1!" + "가".repeat(23)}) {
            changePassword(user, PASSWORD, weak, weak)
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error.code").value("VALIDATION_FAILED"))
                    .andExpect(jsonPath("$.error.fieldErrors[0].field").value("newPassword"));
        }
    }

    @Test
    @DisplayName("소셜로 가입한 계정은 비밀번호를 바꿀 수 없다. 409 SOCIAL_ACCOUNT")
    void socialCannotChangePassword() throws Exception {
        changePassword(socialUser(), PASSWORD, NEW_PASSWORD, NEW_PASSWORD)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("SOCIAL_ACCOUNT"));
    }

    private User socialUser() {
        User social = userRepository.saveAndFlush(User.social("social-me@example.com", "소셜"));
        jdbcTemplate.update(
                "insert into social_accounts (user_id, provider, provider_user_id) values (?, 'KAKAO', 'me-1')",
                social.getId());
        return social;
    }

    /** 응답이 메모리의 엔티티가 아니라 DB 에 저장된 값인지 보려고 비운다. */
    private void flushAndClear() {
        em.flush();
        em.clear();
    }

    private ResultActions getMe(User target) throws Exception {
        return mockMvc.perform(get("/api/v1/users/me").header(HttpHeaders.AUTHORIZATION, bearer(target.getId())));
    }

    private ResultActions patchMe(String body) throws Exception {
        return mockMvc.perform(patch("/api/v1/users/me")
                .header(HttpHeaders.AUTHORIZATION, bearer(user.getId()))
                .contentType(MediaType.APPLICATION_JSON)
                .content(body));
    }

    private ResultActions changePassword(User target, String current, String newPassword, String confirm)
            throws Exception {
        return mockMvc.perform(patch("/api/v1/users/me/password")
                .header(HttpHeaders.AUTHORIZATION, bearer(target.getId()))
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"currentPassword": "%s", "newPassword": "%s", "newPasswordConfirm": "%s"}
                        """.formatted(current, newPassword, confirm)));
    }

    /** 재설정 메일을 받은 것과 같은 상태로 만들고, 링크의 토큰을 돌려준다. */
    private String receiveResetLink() {
        String token = "reset-token-" + System.nanoTime();
        passwordResetTokenRepository.save(token, user.getId(), Duration.ofMinutes(30));
        passwordResetTokenRepository.replacePrevious(token, user.getId(), Duration.ofMinutes(30));
        return token;
    }

    private ResultActions confirmReset(String token) throws Exception {
        return mockMvc.perform(post("/api/v1/auth/password-reset/confirm")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"token": "%s", "newPassword": "Reset123!", "newPasswordConfirm": "Reset123!"}
                        """.formatted(token)));
    }

    private ResultActions login(String password) throws Exception {
        return mockMvc.perform(post("/api/v1/auth/login")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"email": "%s", "password": "%s"}
                        """.formatted(EMAIL, password)));
    }

    private ResultActions refresh(Cookie cookie) throws Exception {
        return mockMvc.perform(post("/api/v1/auth/token/refresh").cookie(cookie));
    }

    private String bearer(long userId) {
        return "Bearer " + jwtProvider.createAccessToken(userId);
    }
}
