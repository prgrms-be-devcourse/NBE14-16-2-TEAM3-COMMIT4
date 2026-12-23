package com.back.domain.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.back.domain.auth.controller.RefreshTokenCookie;
import com.back.domain.auth.dto.SignupRequest;
import com.back.domain.auth.mail.EmailSender;
import com.back.domain.auth.repository.EmailCodeRepository;
import com.back.domain.auth.service.SignupService;
import com.back.domain.notification.entity.NotificationSetting;
import com.back.domain.notification.entity.NotificationTiming;
import com.back.domain.notification.entity.TimingKind;
import com.back.domain.notification.repository.NotificationSettingRepository;
import com.back.domain.notification.repository.NotificationTimingRepository;
import com.back.domain.user.entity.TermsAgreement;
import com.back.domain.user.entity.TermsType;
import com.back.domain.user.entity.User;
import com.back.domain.user.repository.TermsAgreementRepository;
import com.back.domain.user.repository.UserRepository;
import com.back.global.security.JwtProvider;
import com.back.support.IntegrationTest;
import com.jayway.jsonpath.JsonPath;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.RequestBuilder;
import org.springframework.transaction.annotation.Transactional;

/** 가입 이메일 코드 보내기와 회원가입 (명세 1-1, 1-2). Redis 는 테스트끼리 함께 쓰므로 테스트마다 다른 이메일을 쓴다. */
@IntegrationTest
@AutoConfigureMockMvc
@Transactional
@Import(SignupIntegrationTest.MailConfig.class)
class SignupIntegrationTest {

    private static final AtomicInteger SEQUENCE = new AtomicInteger();
    private static final String PASSWORD = "Abcd123!";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private RecordingEmailSender emailSender;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private TermsAgreementRepository termsAgreementRepository;

    @Autowired
    private NotificationSettingRepository notificationSettingRepository;

    @Autowired
    private NotificationTimingRepository notificationTimingRepository;

    @Autowired
    private JwtProvider jwtProvider;

    @Autowired
    private SignupService signupService;

    @Autowired
    private EmailCodeRepository emailCodeRepository;

    private String email;

    @BeforeEach
    void setUp() {
        email = "signup" + SEQUENCE.incrementAndGet() + "-" + System.nanoTime() + "@example.com";
    }

    @Test
    @DisplayName("코드를 받아 가입하면 201, 바로 로그인되고 약관·알림 설정이 함께 만들어진다")
    void signup() throws Exception {
        String code = sendCode(email);

        MvcResult result = mockMvc.perform(signup(email, code, "지원", PASSWORD, PASSWORD, true, true, true))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.user.email").value(email))
                .andExpect(jsonPath("$.data.user.nickname").value("지원"))
                .andExpect(jsonPath("$.data.user.careerProfileFilled").value(false))
                .andReturn();

        User user = userRepository.findByEmail(email).orElseThrow();
        assertThat(user.isEmailVerified()).isTrue();
        assertThat(user.getPasswordHash()).startsWith("{bcrypt}");

        String accessToken = JsonPath.read(result.getResponse().getContentAsString(), "$.data.accessToken");
        assertThat(jwtProvider.parseAccessToken(accessToken)).isEqualTo(user.getId());
        assertThat(result.getResponse().getCookie(RefreshTokenCookie.NAME)).isNotNull();

        Map<TermsType, Boolean> terms = termsAgreementRepository.findByUserId(user.getId()).stream()
                .collect(Collectors.toMap(TermsAgreement::getTermsType, TermsAgreement::isAgreed));
        assertThat(terms)
                .containsEntry(TermsType.SERVICE, true)
                .containsEntry(TermsType.PRIVACY, true)
                .containsEntry(TermsType.RECOMMEND_NOTI, true);

        NotificationSetting setting =
                notificationSettingRepository.findById(user.getId()).orElseThrow();
        assertThat(setting.isWebEnabled()).isTrue();
        assertThat(setting.isRecommendEnabled()).isTrue();
        assertThat(notificationTimingRepository.findByUserId(user.getId()))
                .extracting(NotificationTiming::getKind, NotificationTiming::getDaysBefore)
                .containsExactlyInAnyOrder(
                        org.assertj.core.groups.Tuple.tuple(TimingKind.SCHEDULE, 3),
                        org.assertj.core.groups.Tuple.tuple(TimingKind.DEADLINE, 3));
    }

    @Test
    @DisplayName("선택 약관에 동의하지 않으면 추천 알림이 꺼진 채로 시작한다")
    void signupWithoutOptionalTerms() throws Exception {
        String code = sendCode(email);

        mockMvc.perform(signup(email, code, "지원", PASSWORD, PASSWORD, true, true, false))
                .andExpect(status().isCreated());

        long userId = userRepository.findByEmail(email).orElseThrow().getId();
        assertThat(notificationSettingRepository.findById(userId).orElseThrow().isRecommendEnabled())
                .isFalse();
    }

    @Test
    @DisplayName("이메일은 소문자로 저장해서, 대문자로 가입해도 소문자로 로그인된다")
    void emailIsNormalized() throws Exception {
        String mixedCase = email.toUpperCase(Locale.ROOT);
        String code = sendCode(mixedCase);

        mockMvc.perform(signup(mixedCase, code, "지원", PASSWORD, PASSWORD, true, true, false))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.user.email").value(email));
        mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email": "%s", "password": "%s"}
                                """.formatted(email, PASSWORD)))
                .andExpect(status().isOk());
    }

    @Test
    @DisplayName("이미 가입한 이메일이면 코드 보내기와 가입 모두 409 EMAIL_ALREADY_EXISTS")
    void emailAlreadyExists() throws Exception {
        String code = sendCode(email);
        mockMvc.perform(signup(email, code, "지원", PASSWORD, PASSWORD, true, true, false))
                .andExpect(status().isCreated());

        mockMvc.perform(sendCodeRequest(email))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("EMAIL_ALREADY_EXISTS"));
        mockMvc.perform(signup(email, code, "다른", PASSWORD, PASSWORD, true, true, false))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("EMAIL_ALREADY_EXISTS"));
    }

    @Test
    @DisplayName("1분 안에 코드를 다시 요청하면 429 TOO_MANY_REQUESTS")
    void resendTooSoon() throws Exception {
        sendCode(email);

        mockMvc.perform(sendCodeRequest(email))
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.error.code").value("TOO_MANY_REQUESTS"));
    }

    @Test
    @DisplayName("코드가 틀리면 400 INVALID_VERIFICATION_CODE, 5번 틀리면 코드가 무효가 된다")
    void wrongCode() throws Exception {
        String code = sendCode(email);
        String wrong = code.equals("000000") ? "111111" : "000000";

        for (int i = 0; i < 4; i++) {
            mockMvc.perform(signup(email, wrong, "지원", PASSWORD, PASSWORD, true, true, false))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error.code").value("INVALID_VERIFICATION_CODE"));
        }
        mockMvc.perform(signup(email, wrong, "지원", PASSWORD, PASSWORD, true, true, false))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("VERIFICATION_CODE_EXPIRED"));
        mockMvc.perform(signup(email, code, "지원", PASSWORD, PASSWORD, true, true, false))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("VERIFICATION_CODE_EXPIRED"));
    }

    @Test
    @DisplayName("코드를 받지 않고 가입하면 400 VERIFICATION_CODE_EXPIRED")
    void noCode() throws Exception {
        mockMvc.perform(signup(email, "123456", "지원", PASSWORD, PASSWORD, true, true, false))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("VERIFICATION_CODE_EXPIRED"));
    }

    @Test
    @DisplayName("비밀번호와 확인이 다르면 400 PASSWORD_MISMATCH")
    void passwordMismatch() throws Exception {
        String code = sendCode(email);

        mockMvc.perform(signup(email, code, "지원", PASSWORD, "Abcd123?", true, true, false))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("PASSWORD_MISMATCH"));
    }

    @Test
    @DisplayName("필수 약관에 동의하지 않으면 400 REQUIRED_TERMS_NOT_AGREED")
    void requiredTermsNotAgreed() throws Exception {
        String code = sendCode(email);

        mockMvc.perform(signup(email, code, "지원", PASSWORD, PASSWORD, true, false, true))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("REQUIRED_TERMS_NOT_AGREED"));
    }

    @Test
    @DisplayName("비밀번호 규칙이나 닉네임 규칙을 어기면 400")
    void invalidInput() throws Exception {
        mockMvc.perform(signup(email, "123456", "지원", "abcd1234", "abcd1234", true, true, false))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.fieldErrors[0].field").value("password"));
        mockMvc.perform(signup(email, "123456", "지 원", PASSWORD, PASSWORD, true, true, false))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.fieldErrors[0].field").value("nickname"));
        mockMvc.perform(signup(email, "123456", "열세글자닉네임입니다요요요", PASSWORD, PASSWORD, true, true, false))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.fieldErrors[0].field").value("nickname"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"지\u3000원", "지\u00A0원", "지\u2003원"})
    @DisplayName("전각 공백 같은 유니코드 공백이 든 닉네임도 400 닉네임 오류 (이메일 중복 409 가 아니다)")
    void nicknameWithUnicodeSpace(String nickname) throws Exception {
        String code = sendCode(email);

        mockMvc.perform(signup(email, code, nickname, PASSWORD, PASSWORD, true, true, false))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.error.fieldErrors[0].field").value("nickname"));

        // 코드는 그대로 남아 닉네임만 고쳐 다시 가입할 수 있다.
        mockMvc.perform(signup(email, code, "지원", PASSWORD, PASSWORD, true, true, false))
                .andExpect(status().isCreated());
    }

    @ParameterizedTest
    @ValueSource(strings = {"\u3164", "\u3164\u3164", "\u200B", "지\u200B원", "\u2800", "\uFE0F", "\u200D", "지원\u200D"})
    @DisplayName("한글 채움 문자, 폭 없는 공백처럼 보이지 않는 글자가 든 닉네임은 400 닉네임 오류")
    void nicknameWithInvisibleCharacter(String nickname) throws Exception {
        String code = sendCode(email);

        mockMvc.perform(signup(email, code, nickname, PASSWORD, PASSWORD, true, true, false))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.error.fieldErrors[0].field").value("nickname"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"👨\u200D👩\u200D👧", "👍🏽", "하트❤\uFE0F", "Jiwon_1"})
    @DisplayName("ZWJ 로 이은 이모지, 피부색 이모지, 이모지 모양 바꾸기 문자는 닉네임에 쓸 수 있다")
    void nicknameWithEmoji(String nickname) throws Exception {
        String code = sendCode(email);

        mockMvc.perform(signup(email, code, nickname, PASSWORD, PASSWORD, true, true, false))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.user.nickname").value(nickname));
    }

    @ParameterizedTest
    @ValueSource(ints = {2_500, 500_000})
    @DisplayName("아주 긴 닉네임도 500 이 아니라 400 닉네임 오류 (정규식이 스택을 넘치지 않는다)")
    void veryLongNickname(int repeat) throws Exception {
        String code = sendCode(email);
        // 글자와 결합 문자를 번갈아 넣어 정규식의 두 갈래를 모두 지나게 한다. 5,000자, 100만 자.
        String nickname = "a\u0301".repeat(repeat);

        mockMvc.perform(signup(email, code, nickname, PASSWORD, PASSWORD, true, true, false))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.error.fieldErrors[0].field").value("nickname"));
    }

    @Test
    @DisplayName("메일을 보내지 못하면 500 이고, 대기가 걸리지 않아 바로 다시 받을 수 있다")
    void mailFailureClearsCooldown() throws Exception {
        emailSender.failFor(email);
        mockMvc.perform(sendCodeRequest(email))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.error.code").value("INTERNAL_ERROR"));

        emailSender.stopFailing(email);
        sendCode(email);
    }

    @Test
    @DisplayName("이메일이 아닌 DB 제약에 걸리면 이메일 중복으로 바꾸지 않고, 인증 코드도 지우지 않는다")
    void otherConstraintIsNotDuplicateEmail() throws Exception {
        String code = sendCode(email);
        // 요청 검사를 거치지 않고 서비스를 바로 불러 DB 의 닉네임 제약(ck_users_nickname)에 걸리게 한다.
        SignupRequest request = new SignupRequest(
                email, code, "지 원", PASSWORD, PASSWORD, new SignupRequest.Agreements(true, true, false));

        assertThatThrownBy(() -> signupService.signup(request)).isInstanceOf(DataIntegrityViolationException.class);
        assertThat(emailCodeRepository.verify(email, code, 5)).isEqualTo(EmailCodeRepository.VerifyResult.MATCH);
    }

    @Test
    @DisplayName("64자 안이어도 72바이트가 넘는 비밀번호는 500 이 아니라 400")
    void passwordOverBcryptBytes() throws Exception {
        String code = sendCode(email);
        String longKorean = "Aa1!" + "가".repeat(30); // 34자, 94바이트

        mockMvc.perform(signup(email, code, "지원", longKorean, longKorean, true, true, false))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.error.fieldErrors[0].field").value("password"));
    }

    @Test
    @DisplayName("72바이트 안의 한글 비밀번호로는 가입된다")
    void koreanPasswordWithinBytes() throws Exception {
        String code = sendCode(email);
        String korean = "Aa1!" + "가".repeat(22); // 70바이트

        mockMvc.perform(signup(email, code, "지원", korean, korean, true, true, false))
                .andExpect(status().isCreated());
    }

    private String sendCode(String target) throws Exception {
        mockMvc.perform(sendCodeRequest(target)).andExpect(status().isNoContent());
        String code = emailSender.lastCode(target.toLowerCase(Locale.ROOT));
        assertThat(code).matches("\\d{6}");
        return code;
    }

    private static RequestBuilder sendCodeRequest(String target) {
        return post("/api/v1/auth/email-codes")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"email": "%s"}
                        """.formatted(target));
    }

    private static RequestBuilder signup(
            String email,
            String code,
            String nickname,
            String password,
            String passwordConfirm,
            boolean service,
            boolean privacy,
            boolean recommend) {
        return post("/api/v1/auth/signup")
                .contentType(MediaType.APPLICATION_JSON)
                .header(HttpHeaders.ACCEPT, MediaType.APPLICATION_JSON_VALUE)
                .content("""
                        {
                          "email": "%s",
                          "emailCode": "%s",
                          "nickname": "%s",
                          "password": "%s",
                          "passwordConfirm": "%s",
                          "agreements": {"service": %s, "privacy": %s, "recommendNotification": %s}
                        }
                        """.formatted(email, code, nickname, password, passwordConfirm, service, privacy, recommend));
    }

    /** 보낸 코드를 이메일별로 기억한다. 실제 메일 대신 쓴다. 고른 이메일로는 발송 실패를 흉내 낸다. */
    static class RecordingEmailSender implements EmailSender {

        private final Map<String, String> codes = new ConcurrentHashMap<>();
        private final Set<String> failing = ConcurrentHashMap.newKeySet();

        @Override
        public void sendSignupCode(String email, String code) {
            if (failing.contains(email)) {
                throw new IllegalStateException("메일 발송 실패 (테스트)");
            }
            codes.put(email, code);
        }

        @Override
        public void sendPasswordResetLink(String email, String link) {
            // 가입 테스트에서는 쓰지 않는다.
        }

        void failFor(String email) {
            failing.add(email);
        }

        void stopFailing(String email) {
            failing.remove(email);
        }

        String lastCode(String email) {
            return codes.get(email);
        }
    }

    @TestConfiguration
    static class MailConfig {

        @Bean
        @Primary
        RecordingEmailSender recordingEmailSender() {
            return new RecordingEmailSender();
        }
    }
}
