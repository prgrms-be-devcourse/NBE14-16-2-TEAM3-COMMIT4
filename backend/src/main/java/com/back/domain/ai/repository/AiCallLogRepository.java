package com.back.domain.ai.repository;

import com.back.domain.ai.entity.AiCallLog;
import com.back.domain.ai.entity.AiCallType;
import java.time.LocalDateTime;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface AiCallLogRepository extends JpaRepository<AiCallLog, Long> {

    /** 사용 횟수에 넣은 호출의 수. */
    long countByUserIdAndCallTypeAndCountedTrueAndStartedAtGreaterThanEqual(
            Long userId, AiCallType callType, LocalDateTime from);

    /** 성공 여부, 횟수에 넣었는지와 상관없이 부른 수. 한 종류는 뺀다. */
    long countByUserIdAndCallTypeNotAndStartedAtGreaterThanEqual(Long userId, AiCallType excluded, LocalDateTime from);

    /** 사용 횟수에 넣은 호출과, {@code alive} 뒤에 시작해 아직 끝나지 않은 호출의 수. */
    @Query(
            "select count(l) from AiCallLog l where l.userId = :userId and l.callType = :callType and l.startedAt >= :from"
                    + " and (l.counted = true or (l.errorCode = :inProgress and l.startedAt >= :alive))")
    long countUsedOrInProgress(
            Long userId, AiCallType callType, LocalDateTime from, LocalDateTime alive, String inProgress);

    /** 주인 없는 호출(수집 공고 요건 정리)의 수. */
    long countByUserIdIsNullAndCallTypeAndStartedAtGreaterThanEqual(AiCallType callType, LocalDateTime from);

    /**
     * 서버 전체가 함께 쓰는 상한을 세기 전에 잡는 잠금. 잠글 설정 행이 없어, 늘 있고 요건을 저장할 때 잠기지 않는 지역 처음 값 한 줄을
     * 쓴다. 트랜잭션의 첫 조회로 불러야 앞서 남긴 기록까지 센다.
     */
    @Query(value = "select id from regions order by id limit 1 for update", nativeQuery = true)
    Long lockServerWideCount();

    Optional<AiCallLog> findFirstByUserIdAndCallTypeOrderByIdDesc(Long userId, AiCallType callType);
}
