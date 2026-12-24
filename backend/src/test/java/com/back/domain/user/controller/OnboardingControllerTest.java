package com.back.domain.user.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.back.domain.document.support.DocumentFixture;
import com.back.domain.user.repository.PhoneCodeRepository;
import com.back.domain.user.repository.PhoneCodeRepository.ConsumeResult;
import com.back.domain.user.repository.UserRepository;
import com.back.domain.user.service.PhoneVerificationService;
import com.back.global.security.LoginUser;
import com.back.support.IntegrationTest;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** 휴대폰 인증과 시작하기 진행 상태 (명세 0-A, 0-B, 0-C). 코드는 가짜 발송기가 남긴 로그에서 읽는다. */
@IntegrationTest
@AutoConfigureMockMvc
@ExtendWith(OutputCaptureExtension.class)
class OnboardingControllerTest {

    private static final String BASE = "/api/v1/users/me";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private StringRedisTemplate redis;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private PhoneCodeRepository phoneCodeRepository;

    private DocumentFixture fixture;
    private long userId;
    private String phone;

    @BeforeEach
    void setUp(@Value("${app.storage.path}") String folder) throws Exception {
        fixture = new DocumentFixture(jdbc, folder);
        userId = fixture.createUser();
        phone = randomPhone();
    }

    @AfterEach
    void tearDown() throws Exception {
        fixture.clean();
    }

    @Test
    @DisplayName("가짜 발송기의 코드로 인증하면 번호와 시각이 저장되고 phoneVerified 가 true 가 된다")
    void verify(CapturedOutput output) throws Exception {
        onboarding(false, false, false);

        sendCode(phone).andExpect(status().isNoContent());
        verify(phone, codeFor(phone, output)).andExpect(status().isNoContent());

        assertThat(savedPhone()).isEqualTo(phone);
        assertThat(jdbc.queryForObject(
                        "select abs(timestampdiff(second, phone_verified_at, now())) from users where id = ?",
                        Long.class,
                        userId))
                .isLessThan(60);
        onboarding(true, false, false);
    }

    @Test
    @DisplayName("번호에 하이픈이 있어도 되고, 숫자만 저장한다")
    void hyphens(CapturedOutput output) throws Exception {
        String hyphenated = phone.substring(0, 3) + "-" + phone.substring(3, 7) + "-" + phone.substring(7);

        sendCode(hyphenated).andExpect(status().isNoContent());
        verify(hyphenated, codeFor(phone, output)).andExpect(status().isNoContent());

        assertThat(savedPhone()).isEqualTo(phone);
    }

    @Test
    @DisplayName("코드는 3분 뒤에 사라지고, 사라진 뒤에는 VERIFICATION_CODE_EXPIRED")
    void expires(CapturedOutput output) throws Exception {
        sendCode(phone);
        String code = codeFor(phone, output);
        String key = "user:phone-code:" + userId;
        assertThat(redis.getExpire(key, TimeUnit.MILLISECONDS)).isBetween(170_000L, 180_000L);

        redis.expire(key, Duration.ofMillis(1));
        Thread.sleep(20);

        expectError(verify(phone, code), 400, "VERIFICATION_CODE_EXPIRED");
        onboarding(false, false, false);
    }

    @Test
    @DisplayName("코드가 틀리면 INVALID_VERIFICATION_CODE, 다섯 번째부터는 맞는 코드도 VERIFICATION_CODE_EXPIRED")
    void wrongCode(CapturedOutput output) throws Exception {
        sendCode(phone);
        String code = codeFor(phone, output);
        String wrong = code.equals("000000") ? "000001" : "000000";

        for (int i = 0; i < 4; i++) {
            expectError(verify(phone, wrong), 400, "INVALID_VERIFICATION_CODE");
        }
        expectError(verify(phone, wrong), 400, "VERIFICATION_CODE_EXPIRED");
        expectError(verify(phone, code), 400, "VERIFICATION_CODE_EXPIRED");
        assertThat(savedPhone()).isNull();
    }

    @Test
    @DisplayName("코드를 받은 번호가 아닌 번호로는 인증할 수 없다")
    void otherPhone(CapturedOutput output) throws Exception {
        sendCode(phone);
        String code = codeFor(phone, output);

        expectError(verify(randomPhone(), code), 400, "VERIFICATION_CODE_EXPIRED");
        assertThat(savedPhone()).isNull();
        verify(phone, code).andExpect(status().isNoContent());
    }

    @Test
    @DisplayName("다른 회원은 내 코드로 인증할 수 없다")
    void otherUser(CapturedOutput output) throws Exception {
        sendCode(phone);
        userId = fixture.createUser();

        expectError(verify(phone, codeFor(phone, output)), 400, "VERIFICATION_CODE_EXPIRED");
        assertThat(savedPhone()).isNull();
    }

    @Test
    @DisplayName("한 번 쓴 코드는 다시 쓸 수 없다. 동시에 여러 번 보내도 한 번만 맞는다")
    void codeIsSingleUse() throws Exception {
        phoneCodeRepository.save(userId, phone, "193847", Duration.ofMinutes(3));

        try (var executor = Executors.newFixedThreadPool(8)) {
            var tasks = Stream.generate(() ->
                            (Callable<ConsumeResult>) () -> phoneCodeRepository.consume(userId, phone, "193847", 5))
                    .limit(8)
                    .toList();
            long matched = 0;
            for (var result : executor.invokeAll(tasks)) {
                matched += result.get() == ConsumeResult.MATCH ? 1 : 0;
            }
            assertThat(matched).isEqualTo(1);
        }
    }

    @Test
    @DisplayName("1분 안에 다시 보내면 429. 번호를 바꾸거나 다른 계정으로 같은 번호에 보내도 429")
    void cooldown() throws Exception {
        sendCode(phone).andExpect(status().isNoContent());

        expectError(sendCode(phone), 429, "TOO_MANY_REQUESTS");
        expectError(sendCode(randomPhone()), 429, "TOO_MANY_REQUESTS");
        userId = fixture.createUser();
        expectError(sendCode(phone), 429, "TOO_MANY_REQUESTS");
        // 막힌 요청은 대기를 걸지 않는다. 다른 번호로는 바로 보낼 수 있다.
        sendCode(randomPhone()).andExpect(status().isNoContent());
    }

    @Test
    @DisplayName("다시 보내면 이전 코드는 무효가 되고, 새 번호로 인증하면 번호가 바뀐다")
    void resendAndChangeNumber(CapturedOutput output) throws Exception {
        sendCode(phone);
        verify(phone, codeFor(phone, output)).andExpect(status().isNoContent());

        phoneCodeRepository.clearCooldown(userId, phone);
        sendCode(phone).andExpect(status().isNoContent());
        String oldCode = codeFor(phone, output);
        phoneCodeRepository.clearCooldown(userId, phone);
        String newPhone = randomPhone();
        sendCode(newPhone).andExpect(status().isNoContent());

        expectError(verify(phone, oldCode), 400, "VERIFICATION_CODE_EXPIRED");
        assertThat(savedPhone()).isEqualTo(phone);
        verify(newPhone, codeFor(newPhone, output)).andExpect(status().isNoContent());
        assertThat(savedPhone()).isEqualTo(newPhone);
    }

    @Test
    @DisplayName("문자를 보내지 못하면 대기를 풀어 바로 다시 받을 수 있다")
    void sendFailure() throws Exception {
        PhoneVerificationService failing =
                new PhoneVerificationService(userRepository, phoneCodeRepository, (number, code) -> {
                    throw new IllegalStateException("문자 서비스 오류");
                });

        assertThatThrownBy(() -> failing.sendCode(userId, phone)).isInstanceOf(IllegalStateException.class);

        sendCode(phone).andExpect(status().isNoContent());
    }

    @Test
    @DisplayName("코드가 맞았는데 번호를 저장하지 못하면, 대기를 풀어 바로 새 코드를 받아 인증할 수 있다")
    void saveFailure(CapturedOutput output) throws Exception {
        UserRepository broken = mock(UserRepository.class);
        when(broken.saveVerifiedPhone(anyLong(), anyString(), any())).thenThrow(new QueryTimeoutException("DB 오류"));
        PhoneVerificationService failing =
                new PhoneVerificationService(broken, phoneCodeRepository, (number, code) -> {});
        sendCode(phone).andExpect(status().isNoContent());
        String usedCode = codeFor(phone, output);

        assertThatThrownBy(() -> failing.verify(userId, phone, usedCode)).isInstanceOf(QueryTimeoutException.class);
        assertThat(savedPhone()).isNull();

        sendCode(phone).andExpect(status().isNoContent());
        verify(phone, codeFor(phone, output)).andExpect(status().isNoContent());
        assertThat(savedPhone()).isEqualTo(phone);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {"0212345678", "0101234567", "010123456789", "01212345678", "+821012345678", "abc", "٠١٠١٢٣٤٥٦٧٨"
            })
    @DisplayName("휴대폰 번호가 아니면 400 INVALID_PHONE_NUMBER")
    void invalidPhone(String invalid) throws Exception {
        expectError(sendCode(invalid), 400, "INVALID_PHONE_NUMBER");
    }

    @Test
    @DisplayName("빈칸이면 400 VALIDATION_FAILED")
    void blank() throws Exception {
        expectError(sendCode(" "), 400, "VALIDATION_FAILED");
        expectError(verify(phone, ""), 400, "VALIDATION_FAILED");
    }

    @Test
    @DisplayName("커리어 프로필은 관심 직무, 연차, 스킬이 모두 있어야 채워진 것이다. 신입(0년)도 채운 것이다")
    void careerProfileFilled() throws Exception {
        jdbc.update("insert into career_profiles (user_id, career_years) values (?, null)", userId);
        jdbc.update("insert into career_profile_job_categories (user_id, job_category) values (?, 'BACKEND')", userId);
        String skill = "시작하기-" + UUID.randomUUID();
        jdbc.update("insert into skills (name) values (?)", skill);
        try {
            jdbc.update(
                    "insert into career_profile_skills (user_id, skill_id) select ?, id from skills where name = ?",
                    userId,
                    skill);
            onboarding(false, false, false);

            jdbc.update("update career_profiles set career_years = 0 where user_id = ?", userId);
            onboarding(false, true, false);

            jdbc.update("delete from career_profile_job_categories where user_id = ?", userId);
            onboarding(false, false, false);
        } finally {
            jdbc.update("delete from skills where name = ?", skill);
        }
        jdbc.update("insert into career_profile_job_categories (user_id, job_category) values (?, 'BACKEND')", userId);
        onboarding(false, false, false);
    }

    @Test
    @DisplayName("베이스 이력서가 있어야 hasBaseResume 이 true 다. 베이스 포트폴리오는 세지 않는다")
    void hasBaseResume() throws Exception {
        Long portfolio = fixture.addVersion(fixture.addDocument(userId, "PORTFOLIO", "포트폴리오"), 1, null, "글");
        fixture.setBase(userId, "PORTFOLIO", portfolio);
        Long resume = fixture.addVersion(fixture.addDocument(userId, "RESUME", "이력서"), 1, null, "글");
        onboarding(false, false, false);

        fixture.setBase(userId, "RESUME", resume);
        onboarding(false, false, true);
    }

    @Test
    @DisplayName("탈퇴한 회원의 토큰이면 401 INVALID_TOKEN")
    void withdrawn() throws Exception {
        phoneCodeRepository.save(userId, phone, "193847", Duration.ofMinutes(3));
        jdbc.update("delete from users where id = ?", userId);

        expectError(sendCode(phone), 401, "INVALID_TOKEN");
        expectError(verify(phone, "193847"), 401, "INVALID_TOKEN");
        expectError(call(get(BASE + "/onboarding")), 401, "INVALID_TOKEN");
    }

    @Test
    @DisplayName("로그인하지 않으면 401 LOGIN_REQUIRED")
    void loginRequired() throws Exception {
        for (MockHttpServletRequestBuilder request :
                List.of(post(BASE + "/phone/codes"), post(BASE + "/phone/verify"), get(BASE + "/onboarding"))) {
            expectError(mockMvc.perform(request), 401, "LOGIN_REQUIRED");
        }
    }

    private void onboarding(boolean phoneVerified, boolean careerProfileFilled, boolean hasBaseResume)
            throws Exception {
        call(get(BASE + "/onboarding"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.phoneVerified").value(phoneVerified))
                .andExpect(jsonPath("$.data.careerProfileFilled").value(careerProfileFilled))
                .andExpect(jsonPath("$.data.hasBaseResume").value(hasBaseResume));
    }

    private static void expectError(ResultActions result, int status, String code) throws Exception {
        result.andExpect(status().is(status)).andExpect(jsonPath("$.error.code").value(code));
    }

    private ResultActions sendCode(String phoneNumber) throws Exception {
        return call(post(BASE + "/phone/codes")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                {"phoneNumber": "%s"}
                """.formatted(phoneNumber)));
    }

    private ResultActions verify(String phoneNumber, String code) throws Exception {
        return call(post(BASE + "/phone/verify")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                {"phoneNumber": "%s", "code": "%s"}
                """.formatted(phoneNumber, code)));
    }

    private ResultActions call(MockHttpServletRequestBuilder request) throws Exception {
        return mockMvc.perform(request.with(
                authentication(new UsernamePasswordAuthenticationToken(new LoginUser(userId), null, List.of()))));
    }

    /** 그 번호로 마지막에 보낸 코드. */
    private static String codeFor(String phoneNumber, CapturedOutput output) {
        Matcher matcher = Pattern.compile(phoneNumber + " → (\\d{6})").matcher(output.getOut());
        String code = null;
        while (matcher.find()) {
            code = matcher.group(1);
        }
        assertThat(code).as("로그에 남은 코드").isNotNull();
        return code;
    }

    private String savedPhone() {
        return jdbc.queryForObject("select phone_number from users where id = ?", String.class, userId);
    }

    private static String randomPhone() {
        return "010" + ThreadLocalRandom.current().nextInt(10_000_000, 100_000_000);
    }
}
