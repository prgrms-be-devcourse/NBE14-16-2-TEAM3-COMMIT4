package com.back.domain.ai.repository;

import com.back.domain.ai.entity.AiCallLog;
import com.back.domain.ai.entity.AiCallType;
import java.time.LocalDateTime;
import org.springframework.data.jpa.repository.JpaRepository;

public interface AiCallLogRepository extends JpaRepository<AiCallLog, Long> {

    /** 사용 횟수에 넣은 호출의 수. */
    long countByUserIdAndCallTypeAndCountedTrueAndStartedAtGreaterThanEqual(
            Long userId, AiCallType callType, LocalDateTime from);

    /** 성공 여부, 횟수에 넣었는지와 상관없이 부른 수. 한 종류는 뺀다. */
    long countByUserIdAndCallTypeNotAndStartedAtGreaterThanEqual(Long userId, AiCallType excluded, LocalDateTime from);
}
