package com.back.domain.notification.entity;

import com.back.domain.notification.event.NotificationEvent;
import com.back.domain.notification.event.NotificationEvent.DeadlineUpcoming;
import com.back.domain.notification.event.NotificationEvent.PostingChanged;
import com.back.domain.notification.event.NotificationEvent.PostingsRecommended;
import com.back.domain.notification.event.NotificationEvent.ScheduleUpcoming;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EntityListeners;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import org.springframework.data.annotation.CreatedDate;
import org.springframework.data.jpa.domain.support.AuditingEntityListener;

/** 회원에게 보여 줄 알림 하나. 문구는 만들 때 정해서 그대로 저장한다. 나중에 공고나 일정이 바뀌어도 지난 알림은 바뀌지 않는다. */
@Getter
@Entity
@Table(name = "notifications")
@EntityListeners(AuditingEntityListener.class)
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Notification {

    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("M월 d일 (E)", Locale.KOREAN);
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm", Locale.KOREAN);

    /** 추천 알림에 이름을 적을 회사 수. 같은 회사는 한 번만 세고, 넘으면 "외"를 붙인다. */
    private static final int SHOWN_COMPANIES = 3;

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "user_id", nullable = false)
    private Long userId;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "type", nullable = false, length = 20)
    private NotificationType type;

    @Column(name = "title", nullable = false, length = 200)
    private String title;

    @Column(name = "body", length = 500)
    private String body;

    /** 누르면 갈 지원. 추천 알림이면 null. */
    @Column(name = "application_id")
    private Long applicationId;

    /** 새 추천 공고 수. 추천 알림이 아니면 null. */
    @Column(name = "recommend_count")
    private Integer recommendCount;

    /** 읽은 시각. 읽지 않았으면 null. */
    @Column(name = "read_at")
    private LocalDateTime readAt;

    @CreatedDate
    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    private Notification(
            long userId, NotificationType type, String title, String body, Long applicationId, Integer recommendCount) {
        this.userId = userId;
        this.type = type;
        this.title = title;
        this.body = body;
        this.applicationId = applicationId;
        this.recommendCount = recommendCount;
    }

    public static Notification from(NotificationEvent event) {
        return switch (event) {
            case ScheduleUpcoming e ->
                new Notification(
                        e.userId(),
                        NotificationType.SCHEDULE,
                        e.scheduleTitle(),
                        scheduleBody(e),
                        e.applicationId(),
                        null);
            case DeadlineUpcoming e ->
                new Notification(
                        e.userId(),
                        NotificationType.DEADLINE,
                        e.companyName() + " 공고 마감 " + daysBeforeLabel(e.daysBefore()),
                        e.postingTitle() + " · " + date(e.deadline()),
                        e.applicationId(),
                        null);
            case PostingsRecommended e ->
                new Notification(
                        e.userId(),
                        NotificationType.RECOMMEND,
                        "새 추천 공고 " + e.postingCount() + "개",
                        companies(e.companyNames()),
                        null,
                        e.postingCount());
            case PostingChanged e ->
                new Notification(
                        e.userId(),
                        NotificationType.POSTING_CHANGED,
                        "담은 공고의 내용이 바뀌었어요",
                        e.companyName() + " · " + e.postingTitle(),
                        e.applicationId(),
                        null);
        };
    }

    private static String scheduleBody(ScheduleUpcoming event) {
        String time = event.startTime() == null ? "" : " " + event.startTime().format(TIME);
        return date(event.scheduleDate()) + time + " · " + daysBeforeLabel(event.daysBefore());
    }

    private static String companies(List<String> names) {
        List<String> distinct = names.stream().distinct().toList();
        String shown =
                String.join(", ", distinct.stream().limit(SHOWN_COMPANIES).toList());
        return distinct.size() > SHOWN_COMPANIES ? shown + " 외" : shown;
    }

    private static String date(LocalDate date) {
        return date.format(DATE);
    }

    private static String daysBeforeLabel(int daysBefore) {
        return daysBefore == 0 ? "오늘" : daysBefore + "일 전";
    }
}
