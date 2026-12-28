ALTER TABLE schedules
    ADD COLUMN created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    ADD COLUMN updated_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6);

-- 이미 있는 일정은 만든 시각을 알 수 없어, 그 일정이 달린 진행 단계 줄이 생긴 시각으로 채운다.
-- 일정은 그 줄보다 먼저 생길 수 없으니, 옛 일정이 방금 만들거나 고친 일정으로 보이지 않는다.
UPDATE schedules s
    JOIN application_status_histories h ON h.id = s.status_history_id
SET s.created_at = h.changed_at,
    s.updated_at = h.changed_at;
