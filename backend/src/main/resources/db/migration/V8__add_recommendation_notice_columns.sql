-- 아침 추천 알림(CM4-107)이 "새로 올라온 공고"를 가리는 칸.
ALTER TABLE job_postings
    ADD COLUMN recommend_notified_at DATETIME(6) NULL COMMENT '아침 추천 알림에서 처리한 시각. 값이 있으면 다시 새 공고로 보지 않는다';
ALTER TABLE career_profiles
    ADD COLUMN filled_at DATETIME(6) NULL COMMENT '직무, 연차, 스킬을 처음 모두 채운 시각';

-- 배포 첫날 알림이 쏟아지지 않게 이미 있는 것은 지난 일로 둔다. 시각은 앱처럼 한국 시간이고, 고친 시각(updated_at)은 그대로 둔다.
UPDATE job_postings
SET recommend_notified_at = UTC_TIMESTAMP(6) + INTERVAL 9 HOUR, updated_at = updated_at
WHERE requirement_status = 'DONE';

UPDATE career_profiles p
SET filled_at = UTC_TIMESTAMP(6) + INTERVAL 9 HOUR, updated_at = updated_at
WHERE p.career_years IS NOT NULL
  AND EXISTS (SELECT 1 FROM career_profile_job_categories c WHERE c.user_id = p.user_id)
  AND EXISTS (SELECT 1 FROM career_profile_skills s WHERE s.user_id = p.user_id);
