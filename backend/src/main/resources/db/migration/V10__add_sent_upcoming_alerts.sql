-- 오전 7시 일정, 마감 알림을 보낸 기록. 알림과 한 트랜잭션으로 넣어서, 다시 돌 때 못 보낸 알림만 보낸다.
CREATE TABLE sent_upcoming_alerts (
    kind           VARCHAR(10) NOT NULL,
    target_id      BIGINT      NOT NULL COMMENT 'SCHEDULE 이면 schedules.id, DEADLINE 이면 applications.id',
    target_date    DATE        NOT NULL COMMENT '알릴 때의 일정 날짜나 공고 마감일',
    days_before    INT         NOT NULL,
    application_id BIGINT      NOT NULL,
    created_at     DATETIME(6) NOT NULL,
    PRIMARY KEY (kind, target_id, target_date, days_before),
    KEY idx_sent_upcoming_alerts_application (application_id),
    CONSTRAINT fk_sent_upcoming_alerts_application FOREIGN KEY (application_id) REFERENCES applications (id) ON DELETE CASCADE,
    CONSTRAINT ck_sent_upcoming_alerts_kind CHECK (kind IN ('SCHEDULE', 'DEADLINE')),
    CONSTRAINT ck_sent_upcoming_alerts_days CHECK (days_before IN (0, 1, 3, 7))
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;
