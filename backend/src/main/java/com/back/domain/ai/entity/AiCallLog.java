package com.back.domain.ai.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.LocalDateTime;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/**
 * AI 를 부를 때마다 남기는 기록 한 줄. 하루 사용 횟수는 counted 가 참인 줄을 센다.
 *
 * <p>프롬프트, AI 응답 원문, 문서 내용은 남기지 않는다. 가리키는 것들이 지워져도 기록은 남아야 해서 모두 id 값만 들고 있는다.
 */
@Getter
@Entity
@Table(name = "ai_call_logs")
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class AiCallLog {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "user_id")
    private Long userId;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "call_type", nullable = false, length = 15)
    private AiCallType callType;

    @Column(name = "document_version_id")
    private Long documentVersionId;

    @Column(name = "posting_id")
    private Long postingId;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "result", nullable = false, length = 10)
    private AiCallResult result;

    /** 사용 횟수에 넣는지. 실패와 공고 요건 정리는 항상 거짓이고 DB 도 막는다. */
    @Column(name = "counted", nullable = false)
    private boolean counted;

    @Column(name = "error_code", length = 50)
    private String errorCode;

    @Column(name = "model", length = 50)
    private String model;

    @Column(name = "input_tokens")
    private Integer inputTokens;

    @Column(name = "output_tokens")
    private Integer outputTokens;

    @Column(name = "started_at", nullable = false)
    private LocalDateTime startedAt;

    @Column(name = "finished_at", nullable = false)
    private LocalDateTime finishedAt;

    private AiCallLog(AiCall call, AiCallResult result) {
        this.userId = call.userId();
        this.callType = call.callType();
        this.documentVersionId = call.documentVersionId();
        this.postingId = call.postingId();
        this.model = call.model();
        this.startedAt = call.startedAt();
        this.finishedAt = call.finishedAt();
        this.result = result;
    }

    /**
     * 성공한 호출.
     *
     * @param counted 사용 횟수에 넣는지. 첫 베이스 문서 검토와 분석 불가 판정은 성공이어도 넣지 않는다
     */
    public static AiCallLog success(AiCall call, boolean counted, Integer inputTokens, Integer outputTokens) {
        if (counted && call.callType() == AiCallType.REQUIREMENT) {
            throw new IllegalArgumentException("공고 요건 정리는 사용 횟수에 넣지 않습니다.");
        }
        AiCallLog log = new AiCallLog(call, AiCallResult.SUCCESS);
        log.counted = counted;
        log.inputTokens = inputTokens;
        log.outputTokens = outputTokens;
        return log;
    }

    /** 실패한 호출. 사용 횟수에 넣지 않는다. 응답을 받은 뒤 실패했으면 토큰 수를 넣고, 모르면 null 을 넣는다. */
    public static AiCallLog failed(AiCall call, String errorCode, Integer inputTokens, Integer outputTokens) {
        AiCallLog log = new AiCallLog(call, AiCallResult.FAILED);
        log.errorCode = errorCode;
        log.inputTokens = inputTokens;
        log.outputTokens = outputTokens;
        return log;
    }

    /** 아직 끝을 적지 못한 줄의 error_code. */
    public static final String IN_PROGRESS = "IN_PROGRESS";

    /** 종류별 하루 한도를 건너뛴 호출의 {@link #IN_PROGRESS}. 진행 중에도 종류별 횟수에 세지 않는다. */
    private static final String IN_PROGRESS_SKIPPING_LIMIT = "IN_PROGRESS_SKIPPING_LIMIT";

    /** AI 를 부르기 전에 남기는 줄. 끝까지 고치지 못해도 부른 횟수에 남도록 실패로 적어 둔다. */
    public static AiCallLog started(AiCall call, boolean skipDailyLimit) {
        return failed(call, skipDailyLimit ? IN_PROGRESS_SKIPPING_LIMIT : IN_PROGRESS, null, null);
    }

    /** 먼저 남긴 줄에 끝난 모습을 옮겨 적는다. 누가, 언제 시작해, 무엇을 불렀는지는 그대로다. */
    public void finishAs(AiCallLog outcome) {
        this.result = outcome.result;
        this.counted = outcome.counted;
        this.errorCode = outcome.errorCode;
        this.model = outcome.model;
        this.inputTokens = outcome.inputTokens;
        this.outputTokens = outcome.outputTokens;
        this.finishedAt = outcome.finishedAt;
    }
}
