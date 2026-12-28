package com.back.domain.schedule.entity;

import com.back.domain.application.entity.Application;
import com.back.domain.application.entity.ApplicationStatusHistory;
import com.back.global.entity.BaseEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import java.time.LocalDate;
import java.time.LocalTime;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

@Getter
@Entity
@Table(name = "schedules")
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Schedule extends BaseEntity {

    public static final int MAX_TITLE_LENGTH = 100;

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "application_id", nullable = false)
    private Application application;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "status_history_id", nullable = false)
    private ApplicationStatusHistory statusHistory;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "kind", nullable = false, length = 15)
    private ScheduleKind kind;

    @Column(name = "title", nullable = false, length = MAX_TITLE_LENGTH)
    private String title;

    @Column(name = "schedule_date", nullable = false)
    private LocalDate date;

    @Column(name = "start_time")
    private LocalTime startTime;

    @Column(name = "end_time")
    private LocalTime endTime;

    public Schedule(
            ApplicationStatusHistory statusHistory,
            ScheduleKind kind,
            String title,
            LocalDate date,
            LocalTime startTime,
            LocalTime endTime) {
        this.application = statusHistory.getApplication();
        this.statusHistory = statusHistory;
        change(kind, title, date, startTime, endTime);
    }

    public void change(ScheduleKind kind, String title, LocalDate date, LocalTime startTime, LocalTime endTime) {
        this.kind = kind;
        this.title = title;
        this.date = date;
        this.startTime = startTime;
        this.endTime = endTime;
    }
}
