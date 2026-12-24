package com.back.domain.application.entity;

import com.back.domain.posting.entity.JobPosting;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EntityListeners;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import java.time.LocalDateTime;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.DynamicUpdate;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import org.springframework.data.annotation.CreatedDate;
import org.springframework.data.jpa.domain.support.AuditingEntityListener;

@Getter
@Entity
// 바뀐 칸만 UPDATE 한다. 전체를 쓰면 알림 변경이 그사이 바뀐 status 를 옛 값으로 되돌린다.
@DynamicUpdate
@Table(
        name = "applications",
        uniqueConstraints =
                @UniqueConstraint(
                        name = "uk_applications_user_posting",
                        columnNames = {"user_id", "posting_id"}))
@EntityListeners(AuditingEntityListener.class)
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Application {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "user_id", nullable = false)
    private Long userId;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "posting_id", nullable = false)
    private JobPosting posting;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "status", nullable = false, length = 15)
    private ApplicationStatus status;

    @Column(name = "deadline_alert_on", nullable = false)
    private boolean deadlineAlertOn;

    @CreatedDate
    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    // JPA 는 DB 기본값을 쓰지 않아서 처음 값을 여기서 정한다.
    public Application(Long userId, JobPosting posting) {
        this.userId = userId;
        this.posting = posting;
        this.status = ApplicationStatus.PREPARING;
        this.deadlineAlertOn = true;
    }

    public boolean isDocumentsLocked() {
        return status != ApplicationStatus.PREPARING;
    }

    public void changeStatus(ApplicationStatus status) {
        this.status = status;
    }

    public void changeDeadlineAlert(boolean on) {
        this.deadlineAlertOn = on;
    }
}
