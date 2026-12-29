package com.back.domain.schedule.repository;

import com.back.domain.notification.entity.TimingKind;
import java.time.LocalDate;
import java.time.LocalDateTime;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** 보낸 일정, 마감 알림의 기록. */
@Repository
@RequiredArgsConstructor
public class SentAlertRepository {

    private final JdbcTemplate jdbc;

    /** 알림 하나를 가리키는 값. targetId 는 일정이면 일정 id, 마감이면 지원 id 다. */
    public record AlertKey(TimingKind kind, long targetId, LocalDate targetDate, int daysBefore) {}

    /** 처음 보내는 알림이면 기록하고 true. 다른 서버가 같은 알림을 기록하는 중이면 그 트랜잭션이 끝날 때까지 기다린다. */
    public boolean saveIfAbsent(AlertKey key, long applicationId, LocalDateTime now) {
        return jdbc.update(
                        "insert ignore into sent_upcoming_alerts"
                                + " (kind, target_id, target_date, days_before, application_id, created_at)"
                                + " values (?, ?, ?, ?, ?, ?)",
                        key.kind().name(),
                        key.targetId(),
                        key.targetDate(),
                        key.daysBefore(),
                        applicationId,
                        now)
                == 1;
    }
}
