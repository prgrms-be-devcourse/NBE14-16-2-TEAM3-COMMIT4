-- 점수를 줄 수 없게 된 공고의 줄을 지우지 않고 점수만 비운다. 지우면 알림을 보낸 시각(notified_at)이 사라진다.
ALTER TABLE recommendation_scores
    MODIFY required_score  DECIMAL(5, 2) NULL COMMENT '60점 만점. 점수가 없으면 NULL',
    MODIFY preferred_score DECIMAL(5, 2) NULL COMMENT '25점 만점. 점수가 없으면 NULL',
    MODIFY talent_score    DECIMAL(5, 2) NULL COMMENT '15점 만점. 점수가 없으면 NULL',
    MODIFY total_score     DECIMAL(5, 2) NULL COMMENT '점수가 없으면 NULL';
