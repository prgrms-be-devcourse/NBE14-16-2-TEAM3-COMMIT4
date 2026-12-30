package com.back.domain.ai.service;

import com.back.domain.ai.client.AiCallException;
import com.back.domain.ai.client.AiClient;
import com.back.domain.ai.client.AiFailure;
import com.back.domain.ai.client.AiPrompt;
import com.back.domain.ai.client.AiReply;
import com.back.domain.ai.config.AiProperties;
import com.back.domain.ai.entity.AiCall;
import com.back.domain.ai.entity.AiCallLog;
import com.back.domain.ai.repository.AiCallLogRepository;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Tags;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validator;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Set;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Function;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionOperations;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

/**
 * AI 를 부르는 하나뿐인 길. 불러도 되는지 확인하고, 부르고, 답을 검사하고, 결과와 기록을 함께 저장한다.
 *
 * <pre>{@code
 * Long resultId = aiCallService.call(request, answer -> {
 *     Result saved = resultRepository.save(Result.from(answer));
 *     return AiSaved.counted(saved.getId());
 * });
 * }</pre>
 *
 * <p>보낸 글, 받은 답, 원래 예외의 메시지는 로그에 남기지 않는다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AiCallService {

    private final AiClient aiClient;
    private final AiUsageService aiUsageService;
    private final AiCallLogRepository aiCallLogRepository;
    private final TransactionOperations transaction;
    private final ObjectMapper objectMapper;
    private final Validator validator;
    private final AiProperties properties;
    private final Clock clock;
    private final MeterRegistry meterRegistry;

    /**
     * AI 를 한 번 부른다. 트랜잭션 밖에서 불러야 한다. AI 를 기다리는 동안 DB 연결을 붙잡지 않기 위해서다.
     *
     * @param save 답을 저장하는 일. 호출 기록과 한 트랜잭션에서 실행된다
     * @return save 가 돌려준 값
     * @throws com.back.global.exception.BusinessException 동의가 없거나 횟수를 다 썼을 때. AI 를 부르지 않고 기록도 없다
     * @throws AiCallException 불렀지만 실패했을 때. 실패 기록이 남고 횟수는 쓰지 않는다
     */
    public <T, R> R call(AiCallRequest<T> request, Function<? super T, AiSaved<R>> save) {
        return call(request, () -> {}, save);
    }

    /**
     * {@link #call(AiCallRequest, Function)} 과 같지만, 부르기 전 기록을 남기는 트랜잭션의 맨 처음에 {@code beforeStart} 를 실행한다.
     * 확인과 기록이 한 번에 되어야 하는 상한에 쓴다. 여기서 예외를 던지면 부르지 않고 기록도 없다.
     */
    public <T, R> R call(AiCallRequest<T> request, Runnable beforeStart, Function<? super T, AiSaved<R>> save) {
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("AI 는 트랜잭션 밖에서 불러야 합니다.");
        }
        LocalDateTime startedAt = LocalDateTime.now(clock);
        long logId = recordStart(request, startedAt, beforeStart);
        try {
            AiReply reply = ask(request);
            T answer = parse(reply, request);
            return save(request, logId, startedAt, reply, answer, save);
        } catch (AiCallException e) {
            log.warn("AI 호출 실패: 종류={}, 까닭={}", request.callType(), e.getFailure());
            recordFailure(request, logId, startedAt, e);
            if (e.getFailure() == AiFailure.INTERRUPTED) {
                // 표시를 먼저 되돌리면 실패 기록을 저장하지 못한다.
                Thread.currentThread().interrupt();
            }
            throw e;
        }
    }

    /** 횟수를 확인하고 부르기 전 기록을 남긴다. 사용자 행 잠금은 이 짧은 트랜잭션에서만 잡는다. 남기지 못하면 부르지 않는다. */
    private long recordStart(AiCallRequest<?> request, LocalDateTime startedAt, Runnable beforeStart) {
        return transaction.execute(status -> {
            beforeStart.run();
            aiUsageService.checkAvailableWithLock(request.callType(), request.userId(), request.skipDailyLimit());
            return aiCallLogRepository
                    .save(AiCallLog.started(call(request, null, startedAt, startedAt), request.skipDailyLimit()))
                    .getId();
        });
    }

    private void finish(long logId, AiCallLog outcome) {
        aiCallLogRepository.findById(logId).orElseThrow().finishAs(outcome);
    }

    private AiReply ask(AiCallRequest<?> request) {
        AiPrompt prompt = new AiPrompt(request.callType(), request.instructions(), request.content());
        FutureTask<AiReply> task = new FutureTask<>(() -> aiClient.ask(prompt));
        Thread.ofVirtual().name("ai-call").start(task);
        try {
            return task.get(properties.timeout().toMillis(), TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            task.cancel(true);
            throw new AiCallException(AiFailure.TIMEOUT);
        } catch (InterruptedException e) {
            task.cancel(true);
            throw new AiCallException(AiFailure.INTERRUPTED);
        } catch (ExecutionException e) {
            if (e.getCause() instanceof AiCallException failure) {
                throw failure;
            }
            log.warn("AI 서비스에서 예상하지 못한 예외: {}", e.getCause().getClass().getName());
            throw new AiCallException(AiFailure.PROVIDER_ERROR);
        }
    }

    /** 어떤 예외가 나도 실패 기록이 남고 답의 조각이 새지 않게, 여기서 모두 잡아 까닭만 담은 예외로 바꾼다. */
    private <T> T parse(AiReply reply, AiCallRequest<T> request) {
        if (reply == null) {
            logRejected(request, "NO_ANSWER", "-");
            throw new AiCallException(AiFailure.INVALID_RESPONSE);
        }
        try {
            T answer = objectMapper.readValue(reply.json(), request.answerType());
            if (answer == null) {
                logRejected(request, "NO_ANSWER", "-");
            } else {
                Set<ConstraintViolation<T>> violations = validator.validate(answer);
                // 값과 메시지에는 답의 글이 들어갈 수 있어 검사 이름과 칸 경로만 남긴다.
                violations.forEach(violation -> logRejected(
                        request,
                        violation
                                .getConstraintDescriptor()
                                .getAnnotation()
                                .annotationType()
                                .getSimpleName(),
                        violation.getPropertyPath().toString()));
                if (violations.isEmpty() && request.accepts().test(answer)) {
                    return answer;
                }
            }
        } catch (JacksonException e) {
            logRejected(request, e.getClass().getSimpleName(), path(e));
        } catch (RuntimeException e) {
            log.warn(
                    "AI 의 답을 검사하지 못함: 공고={}, 예외={}",
                    request.postingId(),
                    e.getClass().getName());
        }
        throw failedAfterReply(AiFailure.INVALID_RESPONSE, reply);
    }

    /** 답을 버린 까닭. 보낸 글, 받은 답, 예외 메시지는 넣지 않는다. 공고에 딸리지 않은 호출은 공고 번호가 null 이다. */
    private static void logRejected(AiCallRequest<?> request, String check, String path) {
        log.warn("AI 의 답을 버림: 종류={}, 공고={}, 검사={}, 칸={}", request.callType(), request.postingId(), check, path);
    }

    /** 예: requirements[1].kind. 맨 위에서 틀렸으면 "-". */
    private static String path(JacksonException e) {
        StringBuilder path = new StringBuilder();
        for (JacksonException.Reference step : e.getPath()) {
            if (step.getPropertyName() != null) {
                path.append(path.isEmpty() ? "" : ".").append(step.getPropertyName());
            } else if (step.getIndex() >= 0) {
                path.append('[').append(step.getIndex()).append(']');
            }
        }
        return path.isEmpty() ? "-" : path.toString();
    }

    private <T, R> R save(
            AiCallRequest<T> request,
            long logId,
            LocalDateTime startedAt,
            AiReply reply,
            T answer,
            Function<? super T, AiSaved<R>> save) {
        AiCall call = finished(request, reply.model(), startedAt);
        try {
            R value = transaction.execute(status -> {
                AiSaved<R> saved = save.apply(answer);
                finish(logId, AiCallLog.success(call, saved.counted(), reply.inputTokens(), reply.outputTokens()));
                return saved.value();
            });
            // 저장이 끝난 뒤에 세어야 ai_call_logs 와 맞는다.
            measure(call, "success", "none", reply.inputTokens(), reply.outputTokens());
            return value;
        } catch (RuntimeException e) {
            log.warn("AI 결과를 저장하지 못함: {}", e.getClass().getName());
            throw failedAfterReply(AiFailure.SAVE_FAILED, reply);
        }
    }

    /** 실패 기록까지 실패해도 원래 실패를 가리지 않는다. */
    private void recordFailure(AiCallRequest<?> request, long logId, LocalDateTime startedAt, AiCallException failure) {
        AiCall call = finished(request, failure.getModel(), startedAt);
        String reason = failure.getFailure().name();
        try {
            transaction.executeWithoutResult(status ->
                    finish(logId, AiCallLog.failed(call, reason, failure.getInputTokens(), failure.getOutputTokens())));
            measure(call, "failure", reason, failure.getInputTokens(), failure.getOutputTokens());
        } catch (RuntimeException e) {
            log.error("AI 실패 기록을 남기지 못함: {}", e.getClass().getName());
        }
    }

    /**
     * 그라파나에서 볼 숫자. {@code ai.call.duration} 하나로 호출 수, 실패 수, 걸린 시간을 보고 토큰은 따로 센다. 이름표에는 사용자,
     * 문서, 공고를 가리키는 값을 넣지 않는다. 토큰 수를 모르면 세지 않는다.
     */
    private void measure(AiCall call, String result, String reason, Integer inputTokens, Integer outputTokens) {
        // 모델 이름은 AiMeterConfig 가 정해진 갈래로 묶는다.
        String model = call.model() == null ? "none" : call.model();
        Tags tags = Tags.of("type", call.callType().name(), "result", result, "reason", reason, "model", model);
        // 숫자는 곁가지다. 남기지 못해도 저장한 결과나 실패 까닭을 바꾸지 않는다.
        try {
            meterRegistry.timer("ai.call.duration", tags).record(Duration.between(call.startedAt(), call.finishedAt()));
            if (inputTokens != null) {
                meterRegistry.counter("ai.call.tokens.input", tags).increment(inputTokens);
            }
            if (outputTokens != null) {
                meterRegistry.counter("ai.call.tokens.output", tags).increment(outputTokens);
            }
        } catch (RuntimeException e) {
            log.warn("AI 호출 숫자를 남기지 못함: {}", e.getClass().getName());
        }
    }

    private AiCall finished(AiCallRequest<?> request, String model, LocalDateTime startedAt) {
        return call(request, model, startedAt, LocalDateTime.now(clock));
    }

    private static AiCall call(
            AiCallRequest<?> request, String model, LocalDateTime startedAt, LocalDateTime finishedAt) {
        return new AiCall(
                request.userId(),
                request.callType(),
                request.documentVersionId(),
                request.postingId(),
                model,
                startedAt,
                finishedAt);
    }

    private static AiCallException failedAfterReply(AiFailure failure, AiReply reply) {
        return new AiCallException(failure, reply.model(), reply.inputTokens(), reply.outputTokens());
    }
}
