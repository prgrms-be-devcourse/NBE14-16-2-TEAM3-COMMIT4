package com.back.domain.ai.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.back.domain.ai.client.AiCallException;
import com.back.domain.ai.client.AiFailure;
import com.back.domain.ai.client.AiReply;
import com.back.domain.ai.config.AiProperties;
import com.back.domain.ai.entity.AiCall;
import com.back.domain.ai.entity.AiCallLog;
import com.back.domain.ai.entity.AiCallResult;
import com.back.domain.ai.entity.AiCallType;
import com.back.domain.ai.repository.AiCallLogRepository;
import com.back.domain.user.repository.UserRepository;
import com.back.global.exception.BusinessException;
import com.back.global.exception.ErrorCode;
import com.back.support.IntegrationTest;
import com.back.support.PostingFixture;
import com.back.support.ScriptedAiClient;
import io.micrometer.core.instrument.Meter;
import io.micrometer.core.instrument.Timer;
import io.micrometer.core.instrument.config.MeterFilter;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import jakarta.validation.ValidationException;
import jakarta.validation.Validator;
import jakarta.validation.constraints.NotNull;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionOperations;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

/** AI 를 트랜잭션 밖에서 부르는지도 봐야 해서 테스트에 @Transactional 을 붙이지 않고, 넣은 것을 직접 지운다. */
@IntegrationTest
@ExtendWith(OutputCaptureExtension.class)
class AiCallServiceTest {

    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");
    private static final LocalDateTime NOW = LocalDateTime.of(2026, 12, 23, 23, 50);
    private static final String SECRET = "비밀문서조각";

    @Autowired
    private AiCallLogRepository aiCallLogRepository;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private TransactionTemplate transactionTemplate;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private Validator validator;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    private final ScriptedAiClient aiClient = new ScriptedAiClient();
    private final SimpleMeterRegistry meterRegistry = new SimpleMeterRegistry();
    private Long userId;
    private long lastLogId;

    record Answer(@NotNull String summary) {}

    @BeforeEach
    void setUp() {
        userId = transactionTemplate.execute(status -> PostingFixture.insertUser(jdbcTemplate, "ai-call@example.com"));
        jdbcTemplate.update("update users set ai_consent_at = now() where id = ?", userId);
        lastLogId = jdbcTemplate.queryForObject("select coalesce(max(id), 0) from ai_call_logs", Long.class);
    }

    @AfterEach
    void cleanUp() {
        jdbcTemplate.update("delete from ai_call_logs where id > ?", lastLogId);
        jdbcTemplate.update("delete from users where id = ?", userId);
    }

    @Test
    @DisplayName("성공하면 저장한 값을 돌려주고 기록 한 줄을 남긴다")
    void success() {
        aiClient.reply("{\"summary\": \"좋아요\"}");

        String value = service(NOW)
                .call(request(AiCallType.ANALYSIS, userId), answer -> AiSaved.counted(answer.summary() + "!"));

        assertThat(value).isEqualTo("좋아요!");
        AiCallLog log = onlyLog();
        assertThat(log.getResult()).isEqualTo(AiCallResult.SUCCESS);
        assertThat(log.isCounted()).isTrue();
        assertThat(log.getUserId()).isEqualTo(userId);
        assertThat(log.getCallType()).isEqualTo(AiCallType.ANALYSIS);
        assertThat(log.getModel()).isEqualTo(ScriptedAiClient.MODEL);
        assertThat(log.getInputTokens()).isEqualTo(ScriptedAiClient.INPUT_TOKENS);
        assertThat(log.getOutputTokens()).isEqualTo(ScriptedAiClient.OUTPUT_TOKENS);
        assertThat(log.getStartedAt()).isEqualTo(NOW);
    }

    @Test
    @DisplayName("성공과 실패를 숫자로 남기고 기록의 값과 맞는다")
    void measures() {
        aiClient.reply("{\"summary\": \"x\"}").fail(AiFailure.PROVIDER_ERROR);

        service(NOW).call(request(AiCallType.ANALYSIS, userId), answer -> AiSaved.counted(1));
        AiCallLog success = onlyLog();

        assertThat(timer("success", "none").count()).isEqualTo(1);
        // 갈래로 묶는 일은 AiMeterConfig 가 한다.
        assertThat(timer("success", "none").getId().getTag("model")).isEqualTo(ScriptedAiClient.MODEL);
        assertThat(tokens("input", "success"))
                .isEqualTo(success.getInputTokens().doubleValue());
        assertThat(tokens("output", "success"))
                .isEqualTo(success.getOutputTokens().doubleValue());

        assertThatThrownBy(() -> service(NOW).call(request(AiCallType.ANALYSIS, userId), AiCallServiceTest::unused))
                .isInstanceOf(AiCallException.class);

        assertThat(timer("failure", "PROVIDER_ERROR").count()).isEqualTo(1);
        assertThat(meterRegistry
                        .find("ai.call.tokens.input")
                        .tag("result", "failure")
                        .counter())
                .isNull();
    }

    @Test
    @DisplayName("숫자를 남기다 실패해도 저장한 결과와 성공 기록은 그대로다")
    void measureFailureKeepsSuccess(CapturedOutput output) {
        breakMeters();
        aiClient.reply("{\"summary\": \"x\"}");

        Integer value = service(NOW).call(request(AiCallType.ANALYSIS, userId), answer -> AiSaved.counted(1));

        assertThat(value).isEqualTo(1);
        assertThat(onlyLog().getResult()).isEqualTo(AiCallResult.SUCCESS);
        assertThat(output).doesNotContain("AI 결과를 저장하지 못함");
    }

    @Test
    @DisplayName("숫자를 남기다 실패해도 원래 실패 까닭이 그대로고, 기록을 못 남겼다고 알리지 않는다")
    void measureFailureKeepsReason(CapturedOutput output) {
        breakMeters();
        aiClient.fail(AiFailure.PROVIDER_ERROR);

        assertFailure(NOW, AiFailure.PROVIDER_ERROR);

        assertThat(output).doesNotContain("AI 실패 기록을 남기지 못함");
    }

    private void breakMeters() {
        meterRegistry.config().meterFilter(new MeterFilter() {
            @Override
            public Meter.Id map(Meter.Id id) {
                throw new IllegalStateException("지표 고장");
            }
        });
    }

    private Timer timer(String result, String reason) {
        return meterRegistry
                .get("ai.call.duration")
                .tags("type", "ANALYSIS", "result", result, "reason", reason)
                .timer();
    }

    private double tokens(String direction, String result) {
        return meterRegistry
                .get("ai.call.tokens." + direction)
                .tag("result", result)
                .counter()
                .count();
    }

    @Test
    @DisplayName("분석 불가 판정처럼 횟수를 쓰지 않는 성공도 기록한다")
    void successNotCounted() {
        aiClient.reply("{\"summary\": \"x\"}");

        service(NOW).call(request(AiCallType.ANALYSIS, userId), answer -> AiSaved.notCounted(null));

        assertThat(onlyLog().getResult()).isEqualTo(AiCallResult.SUCCESS);
        assertThat(onlyLog().isCounted()).isFalse();
    }

    @ParameterizedTest
    @EnumSource(
            value = AiFailure.class,
            names = {"RATE_LIMITED", "PROVIDER_ERROR", "REFUSED", "TRUNCATED", "NOT_CONFIGURED"})
    @DisplayName("AI 가 실패하면 까닭만 기록하고 저장도 횟수 세기도 하지 않는다")
    void clientFailure(AiFailure failure) {
        aiClient.fail(failure);

        assertFailure(NOW, failure);

        assertThat(onlyLog().getInputTokens()).isNull();
    }

    @ParameterizedTest
    @ValueSource(strings = {"JSON 아님", "", "null", "{}", "{\"summary\": null}", "[1]"})
    @DisplayName("답이 정한 모양이 아니면 실패로 기록하고, 쓴 토큰은 남긴다")
    void invalidResponse(String json) {
        aiClient.reply(json);

        assertFailure(NOW, AiFailure.INVALID_RESPONSE);

        assertThat(onlyLog().getInputTokens()).isEqualTo(ScriptedAiClient.INPUT_TOKENS);
        assertThat(onlyLog().getModel()).isEqualTo(ScriptedAiClient.MODEL);
    }

    @Test
    @DisplayName("답이 아예 없어도 실패 기록이 남는다")
    void noReply() {
        aiClient.then(prompt -> null);

        assertFailure(NOW, AiFailure.INVALID_RESPONSE);
    }

    @Test
    @DisplayName("검사 도구가 예외를 던져도 실패 기록이 남고, 예외 메시지는 새지 않는다")
    void validatorThrows(CapturedOutput output) {
        Validator broken = mock(Validator.class);
        when(broken.validate(any())).thenThrow(new ValidationException(SECRET));
        aiClient.reply("{\"summary\": \"x\"}");

        AiCallException e = catchThrowableOfType(
                AiCallException.class,
                () -> service(NOW, null, Duration.ofSeconds(5), broken)
                        .call(request(AiCallType.ANALYSIS, userId), AiCallServiceTest::unused));

        assertThat(e.getFailure()).isEqualTo(AiFailure.INVALID_RESPONSE);
        assertThat(e).hasNoCause();
        assertThat(onlyLog().getErrorCode()).isEqualTo("INVALID_RESPONSE");
        assertThat(onlyLog().getInputTokens()).isEqualTo(ScriptedAiClient.INPUT_TOKENS);
        assertThat(output).doesNotContain(SECRET);
    }

    @Test
    @DisplayName("제한 시간을 넘기면 기다리지 않고 실패로 기록한다")
    void timeout() {
        aiClient.then(prompt -> {
            try {
                Thread.sleep(Duration.ofSeconds(30));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return new AiReply("{}", null, null, null);
        });

        assertFailure(service(NOW, null, Duration.ofMillis(200)), AiFailure.TIMEOUT);
    }

    @Test
    @DisplayName("기다리는 중에 멈추라는 신호가 오면 기록을 남기고 신호를 되돌려 놓는다")
    void interrupted() {
        // 답이 먼저 와 있으면 기다리지 않아 신호를 보지 않으므로, 답을 주지 않는다.
        aiClient.then(prompt -> {
            try {
                Thread.sleep(Duration.ofSeconds(30));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return new AiReply("{}", null, null, null);
        });
        Thread.currentThread().interrupt();
        try {
            // 확인하는 DB 조회보다 뒤에 신호가 온 것처럼 만들기 위해 확인은 건너뛰는 요청을 쓴다.
            AiCallException e = catchThrowableOfType(
                    AiCallException.class,
                    () -> service(NOW).call(request(AiCallType.REQUIREMENT, null), AiCallServiceTest::unused));
            assertThat(e.getFailure()).isEqualTo(AiFailure.INTERRUPTED);
        } finally {
            assertThat(Thread.interrupted()).isTrue();
        }
        assertThat(onlyLog().getErrorCode()).isEqualTo("INTERRUPTED");
    }

    @Test
    @DisplayName("결과를 저장하다 실패하면 결과는 되돌리고 실패 기록만 남긴다")
    void saveFailure() {
        aiClient.reply("{\"summary\": \"x\"}");

        assertThatThrownBy(() -> service(NOW).call(request(AiCallType.ANALYSIS, userId), answer -> {
                    jdbcTemplate.update("update users set nickname = '바뀐이름' where id = ?", userId);
                    throw new IllegalStateException(SECRET);
                }))
                .isInstanceOfSatisfying(
                        AiCallException.class, e -> assertThat(e.getFailure()).isEqualTo(AiFailure.SAVE_FAILED));

        assertThat(jdbcTemplate.queryForObject("select nickname from users where id = ?", String.class, userId))
                .isEqualTo("공고테스트");
        assertThat(onlyLog().getResult()).isEqualTo(AiCallResult.FAILED);
        assertThat(onlyLog().isCounted()).isFalse();
        assertThat(onlyLog().getErrorCode()).isEqualTo("SAVE_FAILED");
        assertThat(onlyLog().getInputTokens()).isEqualTo(ScriptedAiClient.INPUT_TOKENS);
    }

    @Test
    @DisplayName("보낸 글, 받은 답, 예외 메시지는 로그와 예외에 남지 않는다")
    void doesNotLeakContent(CapturedOutput output) {
        aiClient.then(prompt -> {
                    throw new IllegalStateException(prompt.content());
                })
                .reply(SECRET)
                .reply("{\"summary\": \"" + SECRET + "\"}");
        AiCallRequest<Answer> request = request(AiCallType.ANALYSIS, userId);

        for (AiFailure expected :
                List.of(AiFailure.PROVIDER_ERROR, AiFailure.INVALID_RESPONSE, AiFailure.SAVE_FAILED)) {
            AiCallException e = catchThrowableOfType(
                    AiCallException.class,
                    () -> service(NOW).call(request, answer -> {
                        throw new IllegalStateException(answer.summary());
                    }));
            assertThat(e.getFailure()).isEqualTo(expected);
            assertThat(e).hasNoCause();
            assertThat(e.getMessage()).doesNotContain(SECRET);
        }

        assertThat(aiClient.prompts().getFirst().content()).contains(SECRET);
        assertThat(aiClient.prompts().getFirst().toString()).doesNotContain(SECRET);
        assertThat(request.toString()).doesNotContain(SECRET);
        assertThat(new AiReply(SECRET, "m", 1, 1).toString()).doesNotContain(SECRET);
        assertThat(output).contains("AI 호출 실패").doesNotContain(SECRET);
    }

    @Test
    @DisplayName("하루 횟수를 다 쓰면 AI 를 부르지 않고 막고, 자정이 지나면 다시 부를 수 있다")
    void dailyLimit() {
        for (int i = 0; i < 5; i++) {
            aiClient.reply("{\"summary\": \"x\"}");
            service(NOW).call(request(AiCallType.ANALYSIS, userId), answer -> AiSaved.counted(null));
        }

        BusinessException e = catchThrowableOfType(
                BusinessException.class,
                () -> service(NOW).call(request(AiCallType.ANALYSIS, userId), AiCallServiceTest::unused));
        assertThat(e.getErrorCode()).isEqualTo(ErrorCode.DAILY_LIMIT_EXCEEDED);
        assertThat(e.getDetails())
                .isEqualTo(Map.of(
                        "usageType",
                        AiCallType.ANALYSIS,
                        "resetAt",
                        OffsetDateTime.parse("2026-12-24T00:00:00+09:00")));
        assertThat(aiClient.prompts()).hasSize(5);
        assertThat(aiCallLogRepository.count()).isEqualTo(5);

        aiClient.reply("{\"summary\": \"x\"}").reply("{\"summary\": \"x\"}");
        service(NOW).call(request(AiCallType.BASE_REVIEW, userId), answer -> AiSaved.counted(null));
        service(NOW.plusMinutes(10)).call(request(AiCallType.ANALYSIS, userId), answer -> AiSaved.counted(null));
        assertThat(aiCallLogRepository.count()).isEqualTo(7);
    }

    @Test
    @DisplayName("하루 전체 상한은 검토와 분석의 실패도 세고, 요건 정리는 세지도 막지도 않는다")
    void dailyCallCap() {
        AiCallService service = service(NOW, 2, Duration.ofSeconds(5));
        aiClient.fail(AiFailure.REFUSED).reply("{\"summary\": \"x\"}").reply("{\"summary\": \"x\"}");
        assertThatThrownBy(() -> service.call(request(AiCallType.ANALYSIS, userId), AiCallServiceTest::unused))
                .isInstanceOf(AiCallException.class);
        service.call(request(AiCallType.REQUIREMENT, userId), answer -> AiSaved.notCounted(null));
        // 요건 정리가 한 번 있어도 아직 한 번 남아 있다.
        service.call(request(AiCallType.BASE_REVIEW, userId), answer -> AiSaved.counted(null));

        for (AiCallType callType : List.of(AiCallType.BASE_REVIEW, AiCallType.ANALYSIS)) {
            BusinessException e = catchThrowableOfType(
                    BusinessException.class, () -> service.call(request(callType, userId), AiCallServiceTest::unused));
            assertThat(e.getErrorCode()).isEqualTo(ErrorCode.DAILY_AI_CALL_LIMIT_EXCEEDED);
            assertThat(e.getDetails()).isEqualTo(Map.of("resetAt", OffsetDateTime.parse("2026-12-24T00:00:00+09:00")));
        }
        aiClient.reply("{\"summary\": \"x\"}");
        service.call(request(AiCallType.REQUIREMENT, userId), answer -> AiSaved.notCounted(null));
        assertThat(aiClient.prompts()).hasSize(4);
    }

    @Test
    @DisplayName("마지막 한 번이 남았을 때 겹쳐 부르면 AI 는 한 번만 불린다")
    void overlappingCallsKeepTypeLimit() {
        for (int i = 0; i < 4; i++) {
            aiClient.reply("{\"summary\": \"x\"}");
            service(NOW).call(request(AiCallType.ANALYSIS, userId), answer -> AiSaved.counted(null));
        }

        BusinessException second = whileCalling(service(NOW), AiCallType.ANALYSIS, AiCallType.ANALYSIS);

        assertThat(second.getErrorCode()).isEqualTo(ErrorCode.DAILY_LIMIT_EXCEEDED);
        assertThat(aiClient.prompts()).hasSize(5);
    }

    @Test
    @DisplayName("다른 종류를 겹쳐 불러도 하루 전체 상한을 넘지 않고, 남은 횟수 안에서는 동시에 된다")
    void overlappingCallsKeepTotalCap() {
        BusinessException second =
                whileCalling(service(NOW, 1, Duration.ofSeconds(5)), AiCallType.ANALYSIS, AiCallType.BASE_REVIEW);
        assertThat(second.getErrorCode()).isEqualTo(ErrorCode.DAILY_AI_CALL_LIMIT_EXCEEDED);

        // 하나를 이미 썼고 상한이 셋이면 둘이 함께 나갈 수 있다.
        assertThat(whileCalling(service(NOW, 3, Duration.ofSeconds(5)), AiCallType.ANALYSIS, AiCallType.BASE_REVIEW))
                .isNull();
    }

    @Test
    @DisplayName("남은 횟수가 하나일 때 동시에 출발한 두 요청 중 정확히 하나만 AI 를 부른다")
    void exactlyOneOfTwoStartingTogether() throws Exception {
        AiCallService service = service(NOW, 1, Duration.ofSeconds(5));
        for (int round = 1; round <= 10; round++) {
            aiClient.reply("{\"summary\": \"x\"}").reply("{\"summary\": \"x\"}");
            CyclicBarrier start = new CyclicBarrier(2);
            Callable<Boolean> call = () -> {
                start.await(5, TimeUnit.SECONDS);
                try {
                    service.call(request(AiCallType.ANALYSIS, userId), answer -> AiSaved.counted(null));
                    return true;
                } catch (BusinessException e) {
                    return false;
                }
            };
            try (ExecutorService threads = Executors.newFixedThreadPool(2)) {
                List<Future<Boolean>> results = threads.invokeAll(List.of(call, call));

                assertThat(List.of(results.get(0).get(), results.get(1).get()))
                        .as("%d번째", round)
                        .containsExactlyInAnyOrder(true, false);
            }
            assertThat(aiClient.prompts()).hasSize(round);
            jdbcTemplate.update("delete from ai_call_logs where id > ?", lastLogId);
        }
    }

    @Test
    @DisplayName("AI 를 부르기 전에 실패 기록을 먼저 남긴다")
    void recordsBeforeCalling() {
        aiClient.then(prompt -> {
            AiCallLog log = onlyLog();
            assertThat(log.getResult()).isEqualTo(AiCallResult.FAILED);
            assertThat(log.getErrorCode()).isEqualTo("IN_PROGRESS");
            return new AiReply("{\"summary\": \"x\"}", ScriptedAiClient.MODEL, 1, 1);
        });

        service(NOW).call(request(AiCallType.ANALYSIS, userId), answer -> AiSaved.counted(null));

        assertThat(onlyLog().getResult()).isEqualTo(AiCallResult.SUCCESS);
        assertThat(onlyLog().getErrorCode()).isNull();
    }

    @Test
    @DisplayName("기록을 먼저 남기지 못하면 AI 를 부르지 않는다")
    void noCallWithoutRecord() {
        AiCallLogRepository broken = mock(AiCallLogRepository.class);
        when(broken.save(any())).thenThrow(new IllegalStateException("저장 실패"));

        assertThatThrownBy(() -> service(NOW, broken, transactionTemplate, null)
                        .call(request(AiCallType.ANALYSIS, userId), AiCallServiceTest::unused))
                .isInstanceOf(IllegalStateException.class);

        assertThat(aiClient.prompts()).isEmpty();
    }

    @Test
    @DisplayName("부른 뒤에 기록을 고치지 못해도 그 호출은 상한에 센다")
    void countsEvenWhenTheResultIsLost() {
        AtomicInteger transactions = new AtomicInteger();
        TransactionOperations onlyFirst = new TransactionOperations() {
            @Override
            public <T> T execute(TransactionCallback<T> action) {
                if (transactions.incrementAndGet() > 1) {
                    throw new IllegalStateException("DB 끊김");
                }
                return transactionTemplate.execute(action);
            }
        };
        aiClient.reply("{\"summary\": \"x\"}");
        assertThatThrownBy(() -> service(NOW, aiCallLogRepository, onlyFirst, 1)
                        .call(request(AiCallType.ANALYSIS, userId), AiCallServiceTest::unused))
                .isInstanceOf(AiCallException.class);

        assertThatThrownBy(() -> service(NOW, 1, Duration.ofSeconds(5))
                        .call(request(AiCallType.ANALYSIS, userId), AiCallServiceTest::unused))
                .isInstanceOf(BusinessException.class);
        assertThat(aiClient.prompts()).hasSize(1);
    }

    @Test
    @DisplayName("끝나지 않고 남은 기록은 AI 를 기다리는 시간이 지나면 종류별 횟수에서 빠진다")
    void leftOverStopsCountingForTheType() {
        for (int i = 0; i < 5; i++) {
            unfinished(NOW.minusSeconds(30));
        }
        assertThatThrownBy(() -> service(NOW).call(request(AiCallType.ANALYSIS, userId), AiCallServiceTest::unused))
                .isInstanceOf(BusinessException.class);
        aiClient.reply("{\"summary\": \"x\"}");

        // 제한 시간 5초에 1분을 더한 것보다 오래됐다.
        service(NOW.plusMinutes(1)).call(request(AiCallType.ANALYSIS, userId), answer -> AiSaved.counted(null));

        assertThat(aiClient.prompts()).hasSize(1);
    }

    @Test
    @DisplayName("종류별 한도를 건너뛰는 요청은 하루 횟수를 다 써도 부르고, 다른 요청은 계속 막는다")
    void skipsTypeLimit() {
        useBaseReviews(3);
        aiClient.reply("{\"summary\": \"x\"}");

        service(NOW).call(firstBaseRequest(), answer -> AiSaved.notCounted(null));

        assertThat(aiClient.prompts()).hasSize(4);
        assertThatThrownBy(() -> service(NOW).call(request(AiCallType.BASE_REVIEW, userId), AiCallServiceTest::unused))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.DAILY_LIMIT_EXCEEDED));
    }

    @Test
    @DisplayName("종류별 한도를 건너뛰는 호출은 진행 중에도 다른 검토의 하루 횟수에 세지 않는다")
    void skippingCallInProgressDoesNotUseTypeLimit() {
        useBaseReviews(2);

        assertThat(whileCalling(service(NOW), firstBaseRequest(), request(AiCallType.BASE_REVIEW, userId)))
                .isNull();
    }

    @Test
    @DisplayName("종류별 한도를 건너뛰어도 진행 중인 호출은 하루 전체 상한에 센다")
    void skippingCallStillUsesTotalCap() {
        BusinessException second = whileCalling(
                service(NOW, 1, Duration.ofSeconds(5)), firstBaseRequest(), request(AiCallType.ANALYSIS, userId));

        assertThat(second.getErrorCode()).isEqualTo(ErrorCode.DAILY_AI_CALL_LIMIT_EXCEEDED);
    }

    @Test
    @DisplayName("종류별 한도를 건너뛰어도 동의와 하루 전체 상한은 확인한다")
    void skippingKeepsConsentAndTotalCap() {
        assertThatThrownBy(() ->
                        service(NOW, 0, Duration.ofSeconds(5)).call(firstBaseRequest(), AiCallServiceTest::unused))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.DAILY_AI_CALL_LIMIT_EXCEEDED));

        jdbcTemplate.update("update users set ai_consent_at = null where id = ?", userId);

        assertThatThrownBy(() -> service(NOW).call(firstBaseRequest(), AiCallServiceTest::unused))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.AI_CONSENT_REQUIRED));
        assertThat(aiClient.prompts()).isEmpty();
    }

    @Test
    @DisplayName("부르기 전 확인도 표시하면 종류별 한도만 건너뛴다")
    void checkAvailableSkipsOnlyTypeLimit() {
        useBaseReviews(3);

        usageService(null).checkAvailable(AiCallType.BASE_REVIEW, userId, true);

        assertThatThrownBy(() -> usageService(null).checkAvailable(AiCallType.BASE_REVIEW, userId, false))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.DAILY_LIMIT_EXCEEDED));
        assertThatThrownBy(() -> usageService(3).checkAvailable(AiCallType.BASE_REVIEW, userId, true))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.DAILY_AI_CALL_LIMIT_EXCEEDED));
        jdbcTemplate.update("update users set ai_consent_at = null where id = ?", userId);
        assertThatThrownBy(() -> usageService(null).checkAvailable(AiCallType.BASE_REVIEW, userId, true))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.AI_CONSENT_REQUIRED));
    }

    private void useBaseReviews(int times) {
        for (int i = 0; i < times; i++) {
            aiClient.reply("{\"summary\": \"x\"}");
            service(NOW).call(request(AiCallType.BASE_REVIEW, userId), answer -> AiSaved.counted(null));
        }
    }

    private AiCallRequest<Answer> firstBaseRequest() {
        return request(AiCallType.BASE_REVIEW, userId).withoutDailyLimit();
    }

    private AiUsageService usageService(Integer dailyCallCap) {
        AiProperties properties = new AiProperties(
                Map.of(AiCallType.BASE_REVIEW, 3, AiCallType.ANALYSIS, 5), dailyCallCap, Duration.ofSeconds(5), true);
        return new AiUsageService(
                aiCallLogRepository,
                userRepository,
                properties,
                Clock.fixed(NOW.atZone(SEOUL).toInstant(), SEOUL));
    }

    private void unfinished(LocalDateTime startedAt) {
        AiCall call = new AiCall(userId, AiCallType.ANALYSIS, null, null, null, startedAt, startedAt);
        transactionTemplate.executeWithoutResult(status -> aiCallLogRepository.save(AiCallLog.started(call, false)));
    }

    /** first 가 AI 를 기다리는 동안 second 를 부른다. second 가 막혔으면 그 까닭, 통과했으면 null. */
    private BusinessException whileCalling(AiCallService service, AiCallType first, AiCallType second) {
        return whileCalling(service, request(first, userId), request(second, userId));
    }

    private BusinessException whileCalling(
            AiCallService service, AiCallRequest<Answer> first, AiCallRequest<Answer> second) {
        AtomicReference<BusinessException> rejected = new AtomicReference<>();
        aiClient.then(prompt -> {
            aiClient.reply("{\"summary\": \"x\"}");
            try {
                service.call(second, answer -> AiSaved.counted(null));
            } catch (BusinessException e) {
                rejected.set(e);
            }
            return new AiReply("{\"summary\": \"x\"}", ScriptedAiClient.MODEL, 1, 1);
        });
        service.call(first, answer -> AiSaved.counted(null));
        return rejected.get();
    }

    @ParameterizedTest
    @EnumSource(
            value = AiCallType.class,
            names = {"BASE_REVIEW", "ANALYSIS"})
    @DisplayName("동의하지 않은 사용자의 문서는 AI 로 보내지 않는다")
    void consentRequired(AiCallType callType) {
        jdbcTemplate.update("update users set ai_consent_at = null where id = ?", userId);

        assertThatThrownBy(() -> service(NOW).call(request(callType, userId), AiCallServiceTest::unused))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.AI_CONSENT_REQUIRED));

        assertThat(aiClient.prompts()).isEmpty();
        assertThat(aiCallLogRepository.count()).isZero();
    }

    @Test
    @DisplayName("공고 요건 정리는 동의와 사용자 없이도 부른다")
    void requirementNeedsNoConsent() {
        jdbcTemplate.update("update users set ai_consent_at = null where id = ?", userId);
        aiClient.reply("{\"summary\": \"x\"}").reply("{\"summary\": \"x\"}");

        service(NOW).call(request(AiCallType.REQUIREMENT, userId), answer -> AiSaved.notCounted(null));
        service(NOW).call(request(AiCallType.REQUIREMENT, null), answer -> AiSaved.notCounted(null));

        assertThat(aiCallLogRepository.findAll())
                .extracting(AiCallLog::getUserId)
                .containsExactlyInAnyOrder(userId, null);
        assertThatThrownBy(() -> request(AiCallType.ANALYSIS, null)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("트랜잭션 안에서 부르면 막는다")
    void rejectsInsideTransaction() {
        assertThatThrownBy(() -> transactionTemplate.executeWithoutResult(
                        status -> service(NOW).call(request(AiCallType.ANALYSIS, userId), AiCallServiceTest::unused)))
                .isInstanceOf(IllegalStateException.class);
        assertThat(aiClient.prompts()).isEmpty();
    }

    private void assertFailure(LocalDateTime now, AiFailure expected) {
        assertFailure(service(now), expected);
    }

    private void assertFailure(AiCallService service, AiFailure expected) {
        assertThatThrownBy(() -> service.call(request(AiCallType.ANALYSIS, userId), AiCallServiceTest::unused))
                .isInstanceOfSatisfying(
                        AiCallException.class, e -> assertThat(e.getFailure()).isEqualTo(expected));
        AiCallLog log = onlyLog();
        assertThat(log.getResult()).isEqualTo(AiCallResult.FAILED);
        assertThat(log.isCounted()).isFalse();
        assertThat(log.getErrorCode()).isEqualTo(expected.name());
    }

    private static AiSaved<Void> unused(Answer answer) {
        throw new AssertionError("저장까지 가면 안 됩니다.");
    }

    private AiCallLog onlyLog() {
        List<AiCallLog> logs = aiCallLogRepository.findAll().stream()
                .filter(log -> log.getId() > lastLogId)
                .toList();
        assertThat(logs).hasSize(1);
        return logs.getFirst();
    }

    private AiCallRequest<Answer> request(AiCallType callType, Long userId) {
        return new AiCallRequest<>(callType, userId, null, null, "요약해 주세요", SECRET, Answer.class);
    }

    private AiCallService service(LocalDateTime now) {
        return service(now, null, Duration.ofSeconds(5));
    }

    private AiCallService service(LocalDateTime now, Integer dailyCallCap, Duration timeout) {
        return service(now, dailyCallCap, timeout, validator);
    }

    private AiCallService service(LocalDateTime now, Integer dailyCallCap, Duration timeout, Validator validator) {
        Clock clock = Clock.fixed(now.atZone(SEOUL).toInstant(), SEOUL);
        AiProperties properties = new AiProperties(
                Map.of(AiCallType.BASE_REVIEW, 3, AiCallType.ANALYSIS, 5), dailyCallCap, timeout, true);
        AiUsageService usageService = new AiUsageService(aiCallLogRepository, userRepository, properties, clock);
        return new AiCallService(
                aiClient,
                usageService,
                aiCallLogRepository,
                transactionTemplate,
                objectMapper,
                validator,
                properties,
                clock,
                meterRegistry);
    }

    private AiCallService service(
            LocalDateTime now, AiCallLogRepository logs, TransactionOperations transaction, Integer dailyCallCap) {
        Clock clock = Clock.fixed(now.atZone(SEOUL).toInstant(), SEOUL);
        AiProperties properties = new AiProperties(
                Map.of(AiCallType.BASE_REVIEW, 3, AiCallType.ANALYSIS, 5), dailyCallCap, Duration.ofSeconds(5), true);
        return new AiCallService(
                aiClient,
                new AiUsageService(logs, userRepository, properties, clock),
                logs,
                transaction,
                objectMapper,
                validator,
                properties,
                clock,
                meterRegistry);
    }
}
