package com.back.domain.auth.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.cookie;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.back.domain.auth.controller.RefreshTokenCookie;
import com.back.domain.auth.controller.SocialAuthController;
import com.back.domain.auth.repository.EmailCodeRepository;
import com.back.domain.auth.repository.SocialSignupTokenRepository;
import com.back.domain.auth.social.SocialProfile;
import com.back.domain.career.service.CareerProfileService;
import com.back.domain.notification.repository.NotificationSettingRepository;
import com.back.domain.notification.repository.NotificationTimingRepository;
import com.back.domain.user.entity.SocialProvider;
import com.back.domain.user.entity.User;
import com.back.domain.user.repository.SocialAccountRepository;
import com.back.domain.user.repository.TermsAgreementRepository;
import com.back.domain.user.repository.UserRepository;
import com.back.global.exception.GlobalExceptionHandler;
import com.back.global.security.JwtProvider;
import com.back.support.IntegrationTest;
import com.jayway.jsonpath.JsonPath;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/**
 * 소셜 로그인과 가입 마치기 (명세 1-6, 1-7).
 *
 * <p>로그인은 소셜 쪽 응답만 가짜로 바꾼 컨트롤러로, 가입 마치기는 실제 앱으로 부른다. 스프링을 하나 더 띄우지 않으려는 것이다.
 */
@IntegrationTest
@AutoConfigureMockMvc
class SocialLoginServiceTest {

    @Autowired
    private MockMvc app;

    @Autowired
    private SocialAccountRepository socialAccountRepository;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private SocialSignupTokenRepository signupTokenRepository;

    @Autowired
    private UserRegistrar userRegistrar;

    @Autowired
    private AuthService authService;

    @Autowired
    private SignupService signupService;

    @Autowired
    private EmailCodeRepository emailCodeRepository;

    @Autowired
    private RefreshTokenCookie refreshTokenCookie;

    @Autowired
    private TermsAgreementRepository termsAgreementRepository;

    @Autowired
    private NotificationSettingRepository settingRepository;

    @Autowired
    private NotificationTimingRepository timingRepository;

    @Autowired
    private JwtProvider jwtProvider;

    @Autowired
    private StringRedisTemplate redis;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private CareerProfileService careerProfileService;

    private MockMvc social;
    private String unique;
    private String email;
    private SocialProfile profile;

    @BeforeEach
    void setUp() {
        unique = UUID.randomUUID().toString();
        email = unique + "@example.com";
        profile = new SocialProfile("id-" + unique, email, true, "김 지원");
        SocialLoginService service = new SocialLoginService(
                (provider, code, redirectUri, state) -> profile,
                socialAccountRepository,
                userRepository,
                signupTokenRepository,
                userRegistrar,
                authService,
                signupService);
        social = MockMvcBuilders.standaloneSetup(
                        new SocialAuthController(service, refreshTokenCookie, careerProfileService))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
    }

    @AfterEach
    void tearDown() {
        jdbc.update("delete from users where email like ?", "%" + unique + "%");
    }

    @ParameterizedTest
    @EnumSource(SocialProvider.class)
    @DisplayName("세 제공자 모두 처음엔 가입하고, 다음엔 바로 로그인된다")
    void signupThenLogin(SocialProvider provider) throws Exception {
        String path = provider.name().toLowerCase(java.util.Locale.ROOT);
        String token = startSignup(path);

        String signedUp = signup(token, "지원", true, true, true)
                .andExpect(status().isCreated())
                .andExpect(cookie().httpOnly(RefreshTokenCookie.NAME, true))
                .andExpect(jsonPath("$.data.user.email").value(email))
                .andExpect(jsonPath("$.data.user.nickname").value("지원"))
                .andExpect(jsonPath("$.data.user.careerProfileFilled").value(false))
                .andReturn()
                .getResponse()
                .getContentAsString(StandardCharsets.UTF_8);
        User user = userRepository.findByEmail(email).orElseThrow();
        assertThat(jwtProvider.parseAccessToken(JsonPath.read(signedUp, "$.data.accessToken")))
                .isEqualTo(user.getId());

        login(path)
                .andExpect(status().isOk())
                .andExpect(cookie().exists(RefreshTokenCookie.NAME))
                .andExpect(jsonPath("$.data.signupRequired").value(false))
                .andExpect(jsonPath("$.data.accessToken").isNotEmpty())
                .andExpect(jsonPath("$.data.user.id").value(user.getId()))
                .andExpect(jsonPath("$.data.signupToken").doesNotExist());
    }

    @Test
    @DisplayName("커리어 정보를 넣은 사용자가 로그인하면 careerProfileFilled 가 true 다")
    void careerProfileFilled() throws Exception {
        signup(startSignup("kakao"), "지원", true, true, true).andExpect(status().isCreated());
        long userId = userRepository.findByEmail(email).orElseThrow().getId();
        jdbc.update("insert into career_profiles (user_id, career_years) values (?, 0)", userId);
        jdbc.update("insert into career_profile_job_categories (user_id, job_category) values (?, 'BACKEND')", userId);
        jdbc.update("insert into career_profile_skills (user_id, skill_id) select ?, min(id) from skills", userId);

        login("kakao")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.user.careerProfileFilled").value(true));
    }

    @Test
    @DisplayName("처음이면 회원을 만들지 않고 가입 토큰, 이메일, 규칙에 맞춘 닉네임을 준다. 토큰은 10분")
    void signupRequired() throws Exception {
        login("kakao")
                .andExpect(status().isOk())
                .andExpect(cookie().doesNotExist(RefreshTokenCookie.NAME))
                .andExpect(jsonPath("$.data.signupRequired").value(true))
                .andExpect(jsonPath("$.data.signupToken").isNotEmpty())
                .andExpect(jsonPath("$.data.email").value(email))
                .andExpect(jsonPath("$.data.suggestedNickname").value("김지원"))
                .andExpect(jsonPath("$.data.emailVerificationRequired").value(false))
                .andExpect(jsonPath("$.data.accessToken").doesNotExist());

        assertThat(userRepository.existsByEmail(email)).isFalse();
        assertThat(SocialLoginService.SIGNUP_TOKEN_TTL).isEqualTo(Duration.ofMinutes(10));
        assertThat(redis.keys("auth:social-signup:*"))
                .isNotEmpty()
                .allSatisfy(key -> assertThat(redis.getExpire(key)).isBetween(1L, 600L));
    }

    @Test
    @DisplayName("닉네임을 받지 못하면 suggestedNickname 은 null 이다")
    void noNickname() throws Exception {
        profile = new SocialProfile("id-" + unique, email, true, null);

        login("google").andExpect(jsonPath("$.data.suggestedNickname").value(nullValue()));
    }

    @ParameterizedTest
    @CsvSource(
            value = {"Jiwon Kim|JiwonKim", "가나다라마바사아자차카타파하|가나다라마바사아자차카타", "abcdefghijk😀x|abcdefghijk", "ㅤ|", "' '|"},
            delimiter = '|')
    @DisplayName("소셜 닉네임은 공백을 빼고 12자로 자르며, 그래도 규칙에 맞지 않으면 추천하지 않는다")
    void suggestNickname(String socialNickname, String expected) {
        assertThat(SocialLoginService.suggestNickname(socialNickname)).isEqualTo(expected);
    }

    @Test
    @DisplayName("가입하면 비밀번호 없는 회원과 약관, 알림 설정이 만들어진다. 인증된 이메일이면 인증 표시도 한다")
    void signupCreatesEverything() throws Exception {
        signup(startSignup("kakao"), "지원", true, true, false).andExpect(status().isCreated());

        User user = userRepository.findByEmail(email).orElseThrow();
        assertThat(user.hasPassword()).isFalse();
        assertThat(user.isEmailVerified()).isTrue();
        assertThat(termsAgreementRepository.findByUserId(user.getId())).hasSize(3);
        assertThat(settingRepository.findById(user.getId()).orElseThrow().isRecommendEnabled())
                .isFalse();
        assertThat(timingRepository.findByUserId(user.getId())).hasSize(2);
    }

    @Test
    @DisplayName("제공자가 이메일을 인증해 주지 않으면 이메일 코드가 맞아야 가입된다. 쓴 코드는 지운다")
    void unverifiedEmail() throws Exception {
        profile = new SocialProfile("id-" + unique, email, false, "지원");
        login("naver").andExpect(jsonPath("$.data.emailVerificationRequired").value(true));
        String token = startSignup("naver");

        expectError(signup(token, null), 400, "INVALID_VERIFICATION_CODE");
        expectError(signup(token, " "), 400, "INVALID_VERIFICATION_CODE");
        expectError(signup(token, "123456"), 400, "VERIFICATION_CODE_EXPIRED");
        emailCodeRepository.save(email, "123456", SignupService.CODE_TTL);
        expectError(signup(token, "000000"), 400, "INVALID_VERIFICATION_CODE");
        assertThat(userRepository.existsByEmail(email)).isFalse();

        signup(token, "123456").andExpect(status().isCreated());

        assertThat(userRepository.findByEmail(email).orElseThrow().isEmailVerified())
                .isTrue();
        assertThat(emailCodeRepository.verify(email, "123456", SignupService.MAX_ATTEMPTS))
                .isEqualTo(EmailCodeRepository.VerifyResult.EXPIRED);
    }

    @Test
    @DisplayName("소셜 로그인과 가입 마치기만 로그인 없이 부른다. 같은 깊이의 다른 주소와 다른 메서드는 막는다")
    void onlyKnownPathsArePublic() throws Exception {
        for (String name : List.of("kakao", "naver", "google", "signup")) {
            app.perform(post("/api/v1/auth/social/" + name)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{}"))
                    .andExpect(status().isBadRequest());
            app.perform(get("/api/v1/auth/social/" + name)).andExpect(status().isUnauthorized());
        }
        app.perform(post("/api/v1/auth/social/link")).andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("이메일을 받지 못하면 400 SOCIAL_EMAIL_REQUIRED. 이미 가입한 사용자는 이메일이 없어도 로그인된다")
    void emailMissing() throws Exception {
        SocialProfile withEmail = profile;
        SocialProfile withoutEmail = new SocialProfile("id-" + unique, null, false, "지원");

        profile = withoutEmail;
        expectError(login("kakao"), 400, "SOCIAL_EMAIL_REQUIRED");

        profile = withEmail;
        signup(startSignup("kakao"), "지원", true, true, false).andExpect(status().isCreated());
        profile = withoutEmail;
        login("kakao").andExpect(jsonPath("$.data.signupRequired").value(false));
    }

    @Test
    @DisplayName("같은 이메일로 이메일 가입한 계정이 있으면 409. 계정을 잇지 않는다. 대문자로 와도 같다")
    void emailRegisteredWithPassword() throws Exception {
        userRepository.save(User.withPassword(email, "지원", "{bcrypt}hash"));
        profile = new SocialProfile("id-" + unique, email.toUpperCase(java.util.Locale.ROOT), true, "지원");

        expectError(login("kakao"), 409, "EMAIL_REGISTERED_WITH_PASSWORD");
        assertThat(socialAccountRepository.findExact(SocialProvider.KAKAO, "id-" + unique))
                .isEmpty();
    }

    @Test
    @DisplayName("다른 소셜로 가입한 이메일이면 409 와 어느 소셜인지 준다. 이메일 로그인도 어느 소셜인지 알려 준다")
    void emailRegisteredWithSocial() throws Exception {
        signup(startSignup("kakao"), "지원", true, true, false).andExpect(status().isCreated());

        expectError(login("google"), 409, "EMAIL_REGISTERED_WITH_SOCIAL")
                .andExpect(jsonPath("$.error.details.provider").value("KAKAO"));
        expectError(
                        app.perform(post("/api/v1/auth/login")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"email\": \"%s\", \"password\": \"Abcd123!\"}".formatted(email))),
                        401,
                        "SOCIAL_ACCOUNT")
                .andExpect(jsonPath("$.error.details.provider").value("KAKAO"));
    }

    @Test
    @DisplayName("대소문자만 다른 소셜 ID 로는 다른 사람의 계정에 로그인되지 않는다")
    void caseSensitiveProviderId() throws Exception {
        signup(startSignup("naver"), "지원", true, true, false).andExpect(status().isCreated());
        profile = new SocialProfile("ID-" + unique, "other-" + email, true, "남");

        login("naver").andExpect(jsonPath("$.data.signupRequired").value(true));
    }

    @Test
    @DisplayName("가입 토큰이 없거나 틀리거나 이미 썼으면 401 INVALID_SIGNUP_TOKEN")
    void invalidSignupToken() throws Exception {
        expectError(signup(null, "지원", true, true, false), 401, "INVALID_SIGNUP_TOKEN");
        expectError(signup("없는-토큰", "지원", true, true, false), 401, "INVALID_SIGNUP_TOKEN");
        String token = startSignup("kakao");
        signup(token, "지원", true, true, false).andExpect(status().isCreated());
        expectError(signup(token, "지원", true, true, false), 401, "INVALID_SIGNUP_TOKEN");
    }

    @Test
    @DisplayName("약관이나 닉네임이 틀리면 400 이고, 고쳐서 같은 토큰으로 가입할 수 있다")
    void retryWithSameToken() throws Exception {
        String token = startSignup("kakao");

        expectError(signup(token, "지원", true, false, true), 400, "REQUIRED_TERMS_NOT_AGREED");
        expectError(signup(token, "지 원", true, true, true), 400, "VALIDATION_FAILED")
                .andExpect(jsonPath("$.error.fieldErrors[*].field", contains("nickname")));

        signup(token, "지원", true, true, true).andExpect(status().isCreated());
    }

    @Test
    @DisplayName("가입 버튼을 동시에 여러 번 눌러도 회원은 하나만 생기고 500 이 나지 않는다")
    void concurrentSignup() throws Exception {
        String token = startSignup("kakao");

        try (var executor = Executors.newFixedThreadPool(4)) {
            List<Callable<Integer>> tasks = Stream.generate(
                            () -> (Callable<Integer>) () -> signup(token, "지원", true, true, false)
                                    .andReturn()
                                    .getResponse()
                                    .getStatus())
                    .limit(4)
                    .toList();
            int created = 0;
            for (var result : executor.invokeAll(tasks)) {
                assertThat(result.get()).isIn(201, 401, 409);
                created += result.get() == 201 ? 1 : 0;
            }
            assertThat(created).isEqualTo(1);
        }
        assertThat(jdbc.queryForObject("select count(*) from users where email = ?", Integer.class, email))
                .isEqualTo(1);
    }

    @Test
    @DisplayName("소셜 쪽 이메일을 바꾼 뒤 두 번째 가입을 마쳐도 회원이 둘 생기지 않는다")
    void sameSocialAccountTwice() throws Exception {
        String first = startSignup("kakao");
        profile = new SocialProfile("id-" + unique, "new-" + email, true, "지원");
        String second = startSignup("kakao");

        signup(first, "지원", true, true, false).andExpect(status().isCreated());
        expectError(signup(second, "지원", true, true, false), 409, "EMAIL_ALREADY_EXISTS");
        assertThat(userRepository.existsByEmail("new-" + email)).isFalse();
    }

    @Test
    @DisplayName("모르는 제공자는 404, 코드가 비면 400. 로그인 없이 부를 수 있고 키가 없으면 SOCIAL_AUTH_FAILED")
    void badRequests() throws Exception {
        expectError(login("facebook"), 404, "NOT_FOUND");
        expectError(login("KAKAO"), 404, "NOT_FOUND");
        expectError(
                social.perform(post("/api/v1/auth/social/kakao")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"authorizationCode\": \"\", \"redirectUri\": \"http://localhost\"}")),
                400,
                "VALIDATION_FAILED");
        expectError(login(app, "kakao"), 400, "SOCIAL_AUTH_FAILED");
    }

    @Test
    @DisplayName("Swagger 문서에 로그인됨과 가입 필요, 두 응답 모양이 나온다")
    void swaggerShowsBothResponses() throws Exception {
        String schemas = "$.components.schemas.";
        app.perform(get("/v3/api-docs"))
                .andExpect(status().isOk())
                .andExpect(jsonPath(
                        schemas + "ApiResponseSocialLoginResponse.properties.data['$ref']",
                        is("#/components/schemas/SocialLoginResponse")))
                .andExpect(jsonPath(
                        schemas + "SocialLoginResponse.oneOf[*]['$ref']",
                        containsInAnyOrder("#/components/schemas/LoggedIn", "#/components/schemas/SignupRequired")))
                .andExpect(jsonPath(schemas + "LoggedIn.properties.accessToken").exists())
                .andExpect(jsonPath(schemas + "SignupRequired.properties.signupToken")
                        .exists());
    }

    private String startSignup(String provider) throws Exception {
        String body = login(provider)
                .andExpect(jsonPath("$.data.signupRequired").value(true))
                .andReturn()
                .getResponse()
                .getContentAsString(StandardCharsets.UTF_8);
        return JsonPath.read(body, "$.data.signupToken");
    }

    private ResultActions login(String provider) throws Exception {
        return login(social, provider);
    }

    private static ResultActions login(MockMvc mockMvc, String provider) throws Exception {
        return mockMvc.perform(post("/api/v1/auth/social/" + provider)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"authorizationCode": "abc", "redirectUri": "http://localhost:3000/oauth/kakao", "state": "xyz"}
                        """));
    }

    private ResultActions signup(String token, String emailCode) throws Exception {
        return app.perform(post("/api/v1/auth/social/signup")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"signupToken": "%s", "emailCode": %s, "nickname": "지원",
                         "agreements": {"service": true, "privacy": true, "recommendNotification": false}}
                        """.formatted(token, emailCode == null ? "null" : "\"" + emailCode + "\"")));
    }

    private ResultActions signup(String token, String nickname, boolean service, boolean privacy, boolean recommend)
            throws Exception {
        return app.perform(post("/api/v1/auth/social/signup")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"signupToken": %s, "nickname": "%s",
                         "agreements": {"service": %s, "privacy": %s, "recommendNotification": %s}}
                        """.formatted(
                                token == null ? "null" : "\"" + token + "\"", nickname, service, privacy, recommend)));
    }

    private static ResultActions expectError(ResultActions result, int status, String code) throws Exception {
        return result.andExpect(status().is(status))
                .andExpect(jsonPath("$.error.code").value(code));
    }
}
