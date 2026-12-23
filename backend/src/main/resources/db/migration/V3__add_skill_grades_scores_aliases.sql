-- 스킬에 자격증과 외국어 시험을 담는다. 급은 묶음 안의 순서로, 점수는 숫자로 비교한다.
ALTER TABLE skills
    ADD COLUMN grade_group VARCHAR(50) NULL COMMENT '급을 서로 비교할 수 있는 묶음. 급이 없으면 NULL',
    ADD COLUMN grade_rank  INT         NULL COMMENT '묶음 안의 순서. 클수록 높은 급',
    ADD COLUMN max_score   INT         NULL COMMENT '점수를 받는 시험의 만점. 점수가 없으면 NULL',
    ADD CONSTRAINT ck_skills_grade CHECK ((grade_group IS NULL) = (grade_rank IS NULL)),
    ADD CONSTRAINT ck_skills_grade_or_score CHECK (grade_group IS NULL OR max_score IS NULL),
    ADD CONSTRAINT ck_skills_max_score CHECK (max_score > 0);

ALTER TABLE career_profile_skills
    ADD COLUMN score INT NULL COMMENT '내 점수. skills.max_score가 있는 스킬만',
    ADD CONSTRAINT ck_cp_skills_score CHECK (score >= 0);

ALTER TABLE normalized_document_skills
    ADD COLUMN score INT NULL COMMENT '문서에서 읽은 점수. skills.max_score가 있는 스킬만' AFTER skill_id,
    ADD CONSTRAINT ck_nd_skills_score CHECK (score >= 0);

ALTER TABLE posting_requirement_skills
    ADD COLUMN min_score INT NULL COMMENT '요구 점수. NULL이면 점수를 따지지 않는다',
    ADD CONSTRAINT ck_pr_skills_min_score CHECK (min_score >= 0);

-- 같은 뜻의 다른 이름. 'Excel' → '엑셀'
CREATE TABLE skill_aliases (
    id       BIGINT       NOT NULL AUTO_INCREMENT,
    alias    VARCHAR(100) NOT NULL,
    skill_id BIGINT       NOT NULL COMMENT '대표 스킬',
    PRIMARY KEY (id),
    UNIQUE KEY uk_skill_aliases_alias (alias),
    KEY idx_skill_aliases_skill (skill_id),
    CONSTRAINT fk_skill_aliases_skill FOREIGN KEY (skill_id) REFERENCES skills (id) ON DELETE CASCADE
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;
