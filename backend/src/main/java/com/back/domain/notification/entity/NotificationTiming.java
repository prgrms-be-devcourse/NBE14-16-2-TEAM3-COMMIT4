package com.back.domain.notification.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.Table;
import java.io.Serializable;
import java.util.List;
import java.util.Set;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/**
 * 알림을 보낼 시점 하나. 예: 마감 알림을 3일 전에. 한 종류에 여러 개를 고를 수 있다(당일, 1일, 3일, 7일 전).
 *
 * <p>행 하나가 곧 값이라 고칠 때는 지우고 새로 넣는다.
 */
@Getter
@Entity
@Table(name = "notification_timings")
@IdClass(NotificationTiming.Key.class)
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class NotificationTiming {

    /** 가입할 때의 처음 값: 일정, 마감 둘 다 3일 전. */
    public static final int DEFAULT_DAYS_BEFORE = 3;

    /** 고를 수 있는 시점: 당일, 1일, 3일, 7일 전. DB 의 CHECK 와 같다. */
    public static final Set<Integer> SELECTABLE_DAYS = Set.of(0, 1, 3, 7);

    @Id
    @Column(name = "user_id")
    private Long userId;

    @Id
    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "kind", length = 10)
    private TimingKind kind;

    @Id
    @Column(name = "days_before")
    private Integer daysBefore;

    public NotificationTiming(long userId, TimingKind kind, int daysBefore) {
        this.userId = userId;
        this.kind = kind;
        this.daysBefore = daysBefore;
    }

    /** 가입할 때 넣는 처음 값들. */
    public static List<NotificationTiming> initial(long userId) {
        return List.of(
                new NotificationTiming(userId, TimingKind.SCHEDULE, DEFAULT_DAYS_BEFORE),
                new NotificationTiming(userId, TimingKind.DEADLINE, DEFAULT_DAYS_BEFORE));
    }

    /** 세 칸을 묶은 기본 키. */
    public record Key(Long userId, TimingKind kind, Integer daysBefore) implements Serializable {}
}
