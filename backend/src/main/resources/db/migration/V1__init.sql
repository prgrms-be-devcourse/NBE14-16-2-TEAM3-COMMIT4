-- 서류핏 스키마 (MySQL 8.0.16 이상)
-- 기준: docs/erd.md, 노션 「요구사항 정의서」 최종본 (2026-12-21) + 팀 ERD 검토 결정 1·2차, 3차 점검 1~5번, API 명세 질문 1~6번, 지원 영역 검토 1~4번 (2026-12-22)
--
-- 삭제 규칙 요약
--   * 회원 탈퇴는 hard delete. users 아래는 모두 CASCADE로 지운다.
--     단, source_version_id와 파일을 가리키는 세 테이블(두 버전 테이블, submitted_documents)의 stored_file_id는 RESTRICT다. MySQL 8.4에서는
--     users를 바로 지워도 통과했지만 CASCADE 순서는 보장되지 않으므로,
--     탈퇴 처리는 applications → documents → users 순서로 지운다.
--     순서가 틀리면 1451 오류로 전체가 롤백될 뿐, 반만 지워지지는 않는다.
--   * 지원에 붙인 문서 버전은 지울 수 없다 (source_version_id RESTRICT).
--   * 베이스 버전을 단독으로 지울 수 없다는 규칙은 서비스에서 막는다.
--     문서째 지우면 base_documents 행이 함께 지워져 그 종류의 베이스가 빈다.
--   * 버전이나 제출 기록이 가리키는 파일은 지울 수 없다 (stored_file_id RESTRICT).
--     '베이스에 반영'으로 공고 안 버전과 내 문서 버전이 같은 파일을 쓰고, 제출한 파일은 끝까지 남겨야 하기 때문이다.
--     서비스는 버전이나 지원을 지운 뒤, 그 파일을 가리키는 행이 세 테이블 어디에도 없을 때만 파일을 지운다.
--   * 저장소의 실제 파일은 커밋된 뒤에 지운다. 지울 storage_key를 같은 트랜잭션에서 file_deletions에 적어 둔다.
--
-- 시각
--   * 모든 DATETIME은 한국 시간(+09:00)이다. DB 연결의 세션 시간대도 +09:00으로 고정한다 (CURRENT_TIMESTAMP가 이것을 따른다).
--
-- DB 밖에 두는 것
--   * 인증 코드(이메일, 휴대폰), 틀린 횟수, 다시 보내기 횟수, 비밀번호 재설정 토큰은 Redis에 둔다 (TTL).
--   * 정형화(검토)가 진행 중이라는 사실은 Redis의 사용자별 검토 락으로만 나타낸다 (검토는 한 번에 하나).
--     DB에는 성공한 결과만 들어가고, 실패는 ai_call_logs에 남는다.
--     검토가 끝나도 베이스와 프로필은 바로 바꾸지 않는다. 사용자가 결과를 확인하고 저장할 때 바꾼다.
--   * 맞춤 분석이 진행 중이라는 사실도 Redis의 사용자별 분석 락으로 나타낸다 (분석은 한 번에 하나).
--     두 락은 서로 막지 않고, 다른 작업도 막지 않는다. TTL은 AI 호출 제한시간보다 길게 잡는다.
--
-- AI 사용 횟수는 ai_call_logs에서 센다 (counted = TRUE, 한국 시간 오늘 0시 이후).
-- 결과 저장과 로그 INSERT는 한 트랜잭션으로 묶는다.
--
-- 함수형 유일 키(uk_job_postings_owner_url)는 JPA로 만들 수 없다.
-- 이 파일을 Flyway V1으로 쓰고 ddl-auto는 validate로 둔다. 테스트는 H2가 아니라 MySQL(Testcontainers)로 돌린다.

SET NAMES utf8mb4;

-- ─────────────────────────── 기준 데이터 ───────────────────────────

CREATE TABLE skills (
    id   BIGINT       NOT NULL AUTO_INCREMENT,
    name VARCHAR(100) NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_skills_name (name)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

CREATE TABLE regions (
    id   BIGINT      NOT NULL AUTO_INCREMENT,
    name VARCHAR(50) NOT NULL COMMENT '원격 포함',
    PRIMARY KEY (id),
    UNIQUE KEY uk_regions_name (name)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

CREATE TABLE talent_tags (
    id   BIGINT      NOT NULL AUTO_INCREMENT,
    name VARCHAR(50) NOT NULL COMMENT '주도성, 협업, 성장, 문제 해결 … (목록 미정)',
    PRIMARY KEY (id),
    UNIQUE KEY uk_talent_tags_name (name)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

-- ─────────────────────────── 회원 ───────────────────────────

CREATE TABLE users (
    id                BIGINT       NOT NULL AUTO_INCREMENT,
    email             VARCHAR(255) NOT NULL,
    nickname          VARCHAR(12)  NOT NULL COMMENT '12자, 공백 불가',
    password_hash     VARCHAR(255) NULL     COMMENT '소셜 가입이면 NULL',
    email_verified_at DATETIME(6)  NULL,
    phone_number      VARCHAR(20)  NULL,
    phone_verified_at DATETIME(6)  NULL,
    theme             VARCHAR(10)  NOT NULL DEFAULT 'LIGHT',
    ai_consent_at     DATETIME(6)  NULL     COMMENT '외부 AI 처리 동의 시각',
    created_at        DATETIME(6)  NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    updated_at        DATETIME(6)  NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
    PRIMARY KEY (id),
    UNIQUE KEY uk_users_email (email),
    CONSTRAINT ck_users_theme CHECK (theme IN ('LIGHT', 'DARK')),
    CONSTRAINT ck_users_nickname CHECK (nickname NOT LIKE '% %')
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

CREATE TABLE social_accounts (
    id               BIGINT       NOT NULL AUTO_INCREMENT,
    user_id          BIGINT       NOT NULL,
    provider         VARCHAR(10)  NOT NULL,
    provider_user_id VARCHAR(255) NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_social_accounts_provider (provider, provider_user_id),
    KEY idx_social_accounts_user (user_id),
    CONSTRAINT fk_social_accounts_user FOREIGN KEY (user_id) REFERENCES users (id) ON DELETE CASCADE,
    CONSTRAINT ck_social_accounts_provider CHECK (provider IN ('KAKAO', 'NAVER', 'GOOGLE'))
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

CREATE TABLE terms_agreements (
    id         BIGINT      NOT NULL AUTO_INCREMENT,
    user_id    BIGINT      NOT NULL,
    terms_type VARCHAR(20) NOT NULL,
    agreed     BOOLEAN     NOT NULL,
    agreed_at  DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    PRIMARY KEY (id),
    KEY idx_terms_agreements_user (user_id, terms_type),
    CONSTRAINT fk_terms_agreements_user FOREIGN KEY (user_id) REFERENCES users (id) ON DELETE CASCADE,
    CONSTRAINT ck_terms_agreements_type CHECK (terms_type IN ('SERVICE', 'PRIVACY', 'RECOMMEND_NOTI'))
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

-- ─────────────────────────── 커리어 프로필 ───────────────────────────

CREATE TABLE career_profiles (
    user_id          BIGINT      NOT NULL,
    career_years     INT         NULL     COMMENT '경력 연수. 0이면 신입. 1~3년 같은 구간은 화면에서 계산',
    education        VARCHAR(10) NULL,
    updated_at       DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
    PRIMARY KEY (user_id),
    CONSTRAINT fk_career_profiles_user FOREIGN KEY (user_id) REFERENCES users (id) ON DELETE CASCADE,
    CONSTRAINT ck_career_profiles_years CHECK (career_years BETWEEN 0 AND 60),
    CONSTRAINT ck_career_profiles_education CHECK (education IN ('HIGH', 'ASSOCIATE', 'BACHELOR', 'MASTER', 'DOCTOR'))
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

CREATE TABLE career_profile_job_categories (
    user_id      BIGINT      NOT NULL,
    job_category VARCHAR(20) NOT NULL,
    PRIMARY KEY (user_id, job_category),
    CONSTRAINT fk_cp_job_categories_profile FOREIGN KEY (user_id) REFERENCES career_profiles (user_id) ON DELETE CASCADE,
    CONSTRAINT ck_cp_job_categories CHECK (job_category IN ('BACKEND', 'FRONTEND', 'FULLSTACK', 'DATA', 'INFRA', 'MOBILE'))
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

CREATE TABLE career_profile_company_sizes (
    user_id      BIGINT      NOT NULL,
    company_size VARCHAR(10) NOT NULL,
    PRIMARY KEY (user_id, company_size),
    CONSTRAINT fk_cp_company_sizes_profile FOREIGN KEY (user_id) REFERENCES career_profiles (user_id) ON DELETE CASCADE,
    CONSTRAINT ck_cp_company_sizes CHECK (company_size IN ('STARTUP', 'SMALL', 'MID', 'LARGE', 'FOREIGN'))
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

CREATE TABLE career_profile_regions (
    user_id   BIGINT NOT NULL,
    region_id BIGINT NOT NULL,
    PRIMARY KEY (user_id, region_id),
    CONSTRAINT fk_cp_regions_profile FOREIGN KEY (user_id) REFERENCES career_profiles (user_id) ON DELETE CASCADE,
    CONSTRAINT fk_cp_regions_region FOREIGN KEY (region_id) REFERENCES regions (id) ON DELETE CASCADE
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

CREATE TABLE career_profile_skills (
    user_id  BIGINT NOT NULL,
    skill_id BIGINT NOT NULL,
    PRIMARY KEY (user_id, skill_id),
    CONSTRAINT fk_cp_skills_profile FOREIGN KEY (user_id) REFERENCES career_profiles (user_id) ON DELETE CASCADE,
    CONSTRAINT fk_cp_skills_skill FOREIGN KEY (skill_id) REFERENCES skills (id) ON DELETE CASCADE
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

-- ─────────────────────────── 공고 ───────────────────────────

CREATE TABLE companies (
    id           BIGINT       NOT NULL AUTO_INCREMENT,
    name         VARCHAR(100) NOT NULL,
    logo_url     VARCHAR(500) NULL,
    company_size VARCHAR(10)  NULL,
    PRIMARY KEY (id),
    KEY idx_companies_name (name),
    CONSTRAINT ck_companies_size CHECK (company_size IN ('STARTUP', 'SMALL', 'MID', 'LARGE', 'FOREIGN'))
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

CREATE TABLE job_postings (
    id                 BIGINT       NOT NULL AUTO_INCREMENT,
    company_id         BIGINT       NOT NULL,
    owner_user_id      BIGINT       NULL     COMMENT '사용자가 가져온 공고만. 본인에게만 보임',
    source_type        VARCHAR(10)  NOT NULL,
    title              VARCHAR(200) NOT NULL,
    job_category       VARCHAR(20)  NULL,
    experience         VARCHAR(50)  NULL     COMMENT '경력 조건 원문 (화면 표시용)',
    min_career_years   INT          NULL     COMMENT '경력 필터용 하한. 신입 0',
    max_career_years   INT          NULL     COMMENT '경력 필터용 상한. NULL이면 상한 없음',
    deadline           DATE         NULL     COMMENT 'NULL이면 상시 채용',
    region_id          BIGINT       NULL,
    source_url         VARCHAR(700) NOT NULL,
    description        MEDIUMTEXT   NULL,
    content_hash       CHAR(64)     NULL     COMMENT '재수집 때 바뀜 비교 (SHA-256)',
    status             VARCHAR(10)  NOT NULL DEFAULT 'OPEN',
    source_removed_at  DATETIME(6)  NULL     COMMENT '원문이 내려간 시각',
    requirement_status VARCHAR(10)  NOT NULL DEFAULT 'PENDING',
    first_collected_at DATETIME(6)  NOT NULL DEFAULT CURRENT_TIMESTAMP(6) COMMENT '새 공고 3일 표시 기준',
    updated_at         DATETIME(6)  NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
    PRIMARY KEY (id),
    -- 수집 공고(owner NULL)끼리, 같은 사용자 안에서 주소가 겹치면 막는다.
    -- 수집 공고가 있는데 내 공고로 또 등록하는 것은 서비스에서 막는다.
    UNIQUE KEY uk_job_postings_owner_url ((IFNULL(owner_user_id, 0)), source_url),
    KEY idx_job_postings_deadline (status, deadline),
    KEY idx_job_postings_owner (owner_user_id),
    KEY idx_job_postings_company (company_id),
    FULLTEXT KEY ftx_job_postings_title (title) WITH PARSER ngram,
    CONSTRAINT fk_job_postings_company FOREIGN KEY (company_id) REFERENCES companies (id),
    CONSTRAINT fk_job_postings_owner FOREIGN KEY (owner_user_id) REFERENCES users (id) ON DELETE CASCADE,
    CONSTRAINT fk_job_postings_region FOREIGN KEY (region_id) REFERENCES regions (id) ON DELETE SET NULL,
    CONSTRAINT ck_job_postings_source_type CHECK (source_type IN ('CRAWLED', 'USER', 'COMPANY')),
    CONSTRAINT ck_job_postings_status CHECK (status IN ('OPEN', 'CLOSED')),
    CONSTRAINT ck_job_postings_req_status CHECK (requirement_status IN ('PENDING', 'DONE', 'FAILED')),
    -- 둘 다 NULL(경력 정보 없음)이거나, 하한이 있고 상한은 없거나 하한 이상이다. 상한만 있는 값은 막는다 ("5년 이하"는 0~5).
    -- CHECK는 UNKNOWN을 통과시키므로 min_career_years IS NOT NULL을 직접 적는다.
    CONSTRAINT ck_job_postings_career CHECK ((min_career_years IS NULL AND max_career_years IS NULL)
        OR (min_career_years IS NOT NULL AND min_career_years BETWEEN 0 AND 60
            AND (max_career_years IS NULL OR max_career_years BETWEEN min_career_years AND 60)))
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

CREATE TABLE job_posting_skills (
    posting_id BIGINT NOT NULL,
    skill_id   BIGINT NOT NULL,
    PRIMARY KEY (posting_id, skill_id),
    KEY idx_job_posting_skills_skill (skill_id),
    CONSTRAINT fk_job_posting_skills_posting FOREIGN KEY (posting_id) REFERENCES job_postings (id) ON DELETE CASCADE,
    CONSTRAINT fk_job_posting_skills_skill FOREIGN KEY (skill_id) REFERENCES skills (id) ON DELETE CASCADE
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

CREATE TABLE posting_requirements (
    id            BIGINT      NOT NULL AUTO_INCREMENT,
    posting_id    BIGINT      NOT NULL,
    kind          VARCHAR(10) NOT NULL,
    content       TEXT        NOT NULL,
    talent_tag_id    BIGINT      NULL COMMENT 'kind = TALENT일 때',
    match_mode       VARCHAR(3)  NULL COMMENT '연결된 기술 판정. ANY: 하나만 맞아도 충족, ALL: 모두 맞아야 충족',
    min_career_years INT         NULL COMMENT '예: 경력 3년 이상 → 3',
    min_education    VARCHAR(10) NULL COMMENT '예: 학사 이상 → BACHELOR',
    sort_order       INT         NOT NULL DEFAULT 0,
    PRIMARY KEY (id),
    KEY idx_posting_requirements_posting (posting_id, kind, sort_order),
    CONSTRAINT fk_posting_requirements_posting FOREIGN KEY (posting_id) REFERENCES job_postings (id) ON DELETE CASCADE,
    CONSTRAINT fk_posting_requirements_tag FOREIGN KEY (talent_tag_id) REFERENCES talent_tags (id) ON DELETE SET NULL,
    CONSTRAINT ck_posting_requirements_kind CHECK (kind IN ('REQUIRED', 'PREFERRED', 'TALENT')),
    CONSTRAINT ck_posting_requirements_match CHECK (match_mode IN ('ANY', 'ALL')),
    CONSTRAINT ck_posting_requirements_years CHECK (min_career_years BETWEEN 0 AND 60),
    CONSTRAINT ck_posting_requirements_edu CHECK (min_education IN ('HIGH', 'ASSOCIATE', 'BACHELOR', 'MASTER', 'DOCTOR'))
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

-- 요건 한 줄이 뜻하는 기술. 추천 점수는 이것과 사용자 기술을 Java로 비교한다.
-- 기술, 연차, 학력 중 어느 기준도 없는 요건은 점수 분모에서 뺀다.
CREATE TABLE posting_requirement_skills (
    requirement_id BIGINT NOT NULL,
    skill_id       BIGINT NOT NULL,
    PRIMARY KEY (requirement_id, skill_id),
    KEY idx_pr_skills_skill (skill_id),
    CONSTRAINT fk_pr_skills_requirement FOREIGN KEY (requirement_id) REFERENCES posting_requirements (id) ON DELETE CASCADE,
    CONSTRAINT fk_pr_skills_skill FOREIGN KEY (skill_id) REFERENCES skills (id) ON DELETE CASCADE
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

-- ─────────────────────────── 내 문서 ───────────────────────────

CREATE TABLE stored_files (
    id             BIGINT       NOT NULL AUTO_INCREMENT,
    user_id        BIGINT       NOT NULL COMMENT '200MB 한도 합산 기준',
    storage_key    VARCHAR(500) NOT NULL,
    original_name  VARCHAR(255) NOT NULL,
    size_bytes     BIGINT       NOT NULL,
    mime_type      VARCHAR(100) NOT NULL,
    extracted_text LONGTEXT     NULL     COMMENT '검색과 버전 비교용. AI 없이 뽑음',
    extract_status VARCHAR(10)  NOT NULL,
    uploaded_at    DATETIME(6)  NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    PRIMARY KEY (id),
    UNIQUE KEY uk_stored_files_storage_key (storage_key),
    KEY idx_stored_files_user (user_id),
    CONSTRAINT fk_stored_files_user FOREIGN KEY (user_id) REFERENCES users (id) ON DELETE CASCADE,
    CONSTRAINT ck_stored_files_size CHECK (size_bytes BETWEEN 0 AND 31457280),
    CONSTRAINT ck_stored_files_extract CHECK (extract_status IN ('SUCCESS', 'FAILED'))
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

-- 저장소에서 지울 파일 목록. stored_files 행을 지우는 트랜잭션에서 넣고, 커밋된 뒤 실제 파일을 지우면 행도 지운다.
-- 탈퇴로 users와 stored_files가 지워져도 남아야 하므로 FK를 두지 않는다.
CREATE TABLE file_deletions (
    id          BIGINT       NOT NULL AUTO_INCREMENT,
    storage_key VARCHAR(500) NOT NULL,
    created_at  DATETIME(6)  NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    PRIMARY KEY (id),
    UNIQUE KEY uk_file_deletions_storage_key (storage_key)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

CREATE TABLE documents (
    id              BIGINT       NOT NULL AUTO_INCREMENT,
    user_id         BIGINT       NOT NULL,
    doc_type        VARCHAR(15)  NOT NULL,
    name            VARCHAR(100) NOT NULL,
    last_version_no INT          NOT NULL DEFAULT 0 COMMENT '지운 번호를 다시 쓰지 않기 위한 카운터',
    created_at      DATETIME(6)  NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    PRIMARY KEY (id),
    KEY idx_documents_user (user_id, doc_type),
    CONSTRAINT fk_documents_user FOREIGN KEY (user_id) REFERENCES users (id) ON DELETE CASCADE,
    CONSTRAINT ck_documents_type CHECK (doc_type IN ('RESUME', 'PORTFOLIO', 'COVER_LETTER', 'ETC'))
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

CREATE TABLE document_versions (
    id             BIGINT       NOT NULL AUTO_INCREMENT,
    document_id    BIGINT       NOT NULL,
    version_no     INT          NOT NULL,
    stored_file_id BIGINT       NOT NULL,
    memo           VARCHAR(500) NULL,
    created_at     DATETIME(6)  NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    PRIMARY KEY (id),
    UNIQUE KEY uk_document_versions_no (document_id, version_no),
    KEY idx_document_versions_file (stored_file_id),
    CONSTRAINT fk_document_versions_document FOREIGN KEY (document_id) REFERENCES documents (id) ON DELETE CASCADE,
    CONSTRAINT fk_document_versions_file FOREIGN KEY (stored_file_id) REFERENCES stored_files (id) ON DELETE RESTRICT
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

CREATE TABLE base_documents (
    user_id             BIGINT      NOT NULL,
    doc_type            VARCHAR(15) NOT NULL,
    document_version_id BIGINT      NOT NULL,
    PRIMARY KEY (user_id, doc_type),
    KEY idx_base_documents_version (document_version_id),
    CONSTRAINT fk_base_documents_user FOREIGN KEY (user_id) REFERENCES users (id) ON DELETE CASCADE,
    CONSTRAINT fk_base_documents_version FOREIGN KEY (document_version_id) REFERENCES document_versions (id) ON DELETE CASCADE,
    CONSTRAINT ck_base_documents_type CHECK (doc_type IN ('RESUME', 'PORTFOLIO', 'COVER_LETTER'))
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

-- 정형화: 문서 버전을 사이트 구조(기술, 꼬리표, 연차, 경험)로 옮긴 결과. 화면 용어는 "검토".
-- 베이스로 등록하려면 반드시 거친다. AI가 하거나(AI) 사용자가 직접 쓴다(MANUAL).
-- 버전을 지우면 결과도 함께 지워진다.
-- 성공한 결과만 저장한다. 진행 중은 Redis 락, 실패는 ai_call_logs가 맡는다.
CREATE TABLE normalized_documents (
    id                  BIGINT      NOT NULL AUTO_INCREMENT,
    document_version_id BIGINT      NOT NULL,
    method              VARCHAR(10) NOT NULL,
    career_years        INT         NULL COMMENT '문서에서 읽은 경력 연수',
    education           VARCHAR(10) NULL COMMENT '문서에서 읽은 최종 학력. 이력서가 아니면 NULL',
    created_at          DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) COMMENT '정형화를 마친 시각',
    PRIMARY KEY (id),
    -- 버전마다 결과는 하나. 베이스가 쓰는 결과가 이것으로 정해진다.
    UNIQUE KEY uk_normalized_documents_version (document_version_id),
    CONSTRAINT fk_normalized_documents_version FOREIGN KEY (document_version_id) REFERENCES document_versions (id) ON DELETE CASCADE,
    CONSTRAINT ck_normalized_documents_method CHECK (method IN ('AI', 'MANUAL')),
    CONSTRAINT ck_normalized_documents_years CHECK (career_years BETWEEN 0 AND 60),
    CONSTRAINT ck_normalized_documents_education CHECK (education IN ('HIGH', 'ASSOCIATE', 'BACHELOR', 'MASTER', 'DOCTOR'))
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

CREATE TABLE normalized_document_skills (
    normalized_document_id BIGINT     NOT NULL,
    skill_id               BIGINT     NOT NULL,
    origin                 VARCHAR(4) NOT NULL COMMENT 'AI: AI가 뽑음, USER: 사용자가 추가하거나 고침',
    PRIMARY KEY (normalized_document_id, skill_id),
    KEY idx_nd_skills_skill (skill_id),
    CONSTRAINT fk_nd_skills_document FOREIGN KEY (normalized_document_id) REFERENCES normalized_documents (id) ON DELETE CASCADE,
    CONSTRAINT fk_nd_skills_skill FOREIGN KEY (skill_id) REFERENCES skills (id) ON DELETE CASCADE,
    CONSTRAINT ck_nd_skills_origin CHECK (origin IN ('AI', 'USER'))
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

-- 이력서에서 읽은 관심 직무와 선호 지역. '올려 둔 문서로 채우기'에서 AI를 다시 부르지 않고 프로필을 채울 때 쓴다.
CREATE TABLE normalized_document_job_categories (
    normalized_document_id BIGINT      NOT NULL,
    job_category           VARCHAR(20) NOT NULL,
    origin                 VARCHAR(4)  NOT NULL,
    PRIMARY KEY (normalized_document_id, job_category),
    CONSTRAINT fk_nd_job_categories_document FOREIGN KEY (normalized_document_id) REFERENCES normalized_documents (id) ON DELETE CASCADE,
    CONSTRAINT ck_nd_job_categories CHECK (job_category IN ('BACKEND', 'FRONTEND', 'FULLSTACK', 'DATA', 'INFRA', 'MOBILE')),
    CONSTRAINT ck_nd_job_categories_origin CHECK (origin IN ('AI', 'USER'))
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

CREATE TABLE normalized_document_regions (
    normalized_document_id BIGINT     NOT NULL,
    region_id              BIGINT     NOT NULL,
    origin                 VARCHAR(4) NOT NULL,
    PRIMARY KEY (normalized_document_id, region_id),
    KEY idx_nd_regions_region (region_id),
    CONSTRAINT fk_nd_regions_document FOREIGN KEY (normalized_document_id) REFERENCES normalized_documents (id) ON DELETE CASCADE,
    CONSTRAINT fk_nd_regions_region FOREIGN KEY (region_id) REFERENCES regions (id) ON DELETE CASCADE,
    CONSTRAINT ck_nd_regions_origin CHECK (origin IN ('AI', 'USER'))
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

CREATE TABLE normalized_document_talent_tags (
    normalized_document_id BIGINT     NOT NULL,
    talent_tag_id          BIGINT     NOT NULL,
    origin                 VARCHAR(4) NOT NULL,
    PRIMARY KEY (normalized_document_id, talent_tag_id),
    KEY idx_nd_tags_tag (talent_tag_id),
    CONSTRAINT fk_nd_tags_document FOREIGN KEY (normalized_document_id) REFERENCES normalized_documents (id) ON DELETE CASCADE,
    CONSTRAINT fk_nd_tags_tag FOREIGN KEY (talent_tag_id) REFERENCES talent_tags (id) ON DELETE CASCADE,
    CONSTRAINT ck_nd_tags_origin CHECK (origin IN ('AI', 'USER'))
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

CREATE TABLE normalized_document_experiences (
    id                     BIGINT     NOT NULL AUTO_INCREMENT,
    normalized_document_id BIGINT     NOT NULL,
    content                TEXT       NOT NULL COMMENT '경력, 경험 한 줄',
    origin                 VARCHAR(4) NOT NULL,
    PRIMARY KEY (id),
    KEY idx_nd_experiences_document (normalized_document_id),
    CONSTRAINT fk_nd_experiences_document FOREIGN KEY (normalized_document_id) REFERENCES normalized_documents (id) ON DELETE CASCADE,
    CONSTRAINT ck_nd_experiences_origin CHECK (origin IN ('AI', 'USER'))
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

-- ─────────────────────────── 지원 현황 ───────────────────────────

CREATE TABLE applications (
    id                BIGINT      NOT NULL AUTO_INCREMENT,
    user_id           BIGINT      NOT NULL,
    posting_id        BIGINT      NOT NULL,
    status            VARCHAR(15) NOT NULL DEFAULT 'PREPARING' COMMENT 'PREPARING이 아니면 붙인 문서가 잠김',
    deadline_alert_on BOOLEAN     NOT NULL DEFAULT TRUE COMMENT '공고별 마감 알림 종',
    created_at        DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) COMMENT '담은 시각',
    PRIMARY KEY (id),
    UNIQUE KEY uk_applications_user_posting (user_id, posting_id),
    KEY idx_applications_user_status (user_id, status, created_at),
    KEY idx_applications_posting (posting_id),
    CONSTRAINT fk_applications_user FOREIGN KEY (user_id) REFERENCES users (id) ON DELETE CASCADE,
    CONSTRAINT fk_applications_posting FOREIGN KEY (posting_id) REFERENCES job_postings (id) ON DELETE CASCADE,
    CONSTRAINT ck_applications_status CHECK (status IN ('PREPARING', 'APPLIED', 'DOC_PASSED', 'INTERVIEW', 'FINAL_PASSED', 'REJECTED'))
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

CREATE TABLE application_status_histories (
    id             BIGINT      NOT NULL AUTO_INCREMENT,
    application_id BIGINT      NOT NULL,
    status         VARCHAR(15) NOT NULL,
    changed_at     DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    PRIMARY KEY (id),
    UNIQUE KEY uk_status_histories_application_id (application_id, id) COMMENT '일정 복합 FK용',
    KEY idx_status_histories_application (application_id, changed_at),
    CONSTRAINT fk_status_histories_application FOREIGN KEY (application_id) REFERENCES applications (id) ON DELETE CASCADE,
    CONSTRAINT ck_status_histories_status CHECK (status IN ('PREPARING', 'APPLIED', 'DOC_PASSED', 'INTERVIEW', 'FINAL_PASSED', 'REJECTED'))
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

CREATE TABLE application_documents (
    id                BIGINT      NOT NULL AUTO_INCREMENT,
    application_id    BIGINT      NOT NULL,
    doc_type          VARCHAR(15) NOT NULL,
    source_version_id BIGINT      NOT NULL COMMENT '출발 버전 (이력서 v2에서 시작)',
    last_version_no   INT         NOT NULL DEFAULT 1 COMMENT '공고 안 버전 번호 카운터. 가져온 문서(출발 버전)가 v1',
    PRIMARY KEY (id),
    UNIQUE KEY uk_application_documents_type (application_id, doc_type),
    KEY idx_application_documents_source (source_version_id),
    CONSTRAINT fk_application_documents_application FOREIGN KEY (application_id) REFERENCES applications (id) ON DELETE CASCADE,
    CONSTRAINT fk_application_documents_source FOREIGN KEY (source_version_id) REFERENCES document_versions (id) ON DELETE RESTRICT,
    CONSTRAINT ck_application_documents_type CHECK (doc_type IN ('RESUME', 'PORTFOLIO', 'COVER_LETTER'))
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

CREATE TABLE application_document_versions (
    id                      BIGINT      NOT NULL AUTO_INCREMENT,
    application_document_id BIGINT      NOT NULL,
    version_no              INT         NOT NULL COMMENT '그 공고 안의 버전. 가져온 문서가 v1이라 2부터',
    stored_file_id          BIGINT      NOT NULL,
    created_at              DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    PRIMARY KEY (id),
    UNIQUE KEY uk_app_doc_versions_no (application_document_id, version_no),
    KEY idx_app_doc_versions_file (stored_file_id),
    CONSTRAINT fk_app_doc_versions_app_doc FOREIGN KEY (application_document_id) REFERENCES application_documents (id) ON DELETE CASCADE,
    CONSTRAINT fk_app_doc_versions_file FOREIGN KEY (stored_file_id) REFERENCES stored_files (id) ON DELETE RESTRICT,
    CONSTRAINT ck_app_doc_versions_no CHECK (version_no >= 2)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

-- 붙인 문서가 잠기는 순간(상태가 '준비 중'에서 다른 상태로 바뀔 때) 그 시점에 붙어 있던 문서를 남긴다.
-- '준비 중'으로 되돌렸다가 다시 바꾸면 새 이력 행에 새 기록이 생기므로 제출 이력이 모두 남는다. 가장 최근 것이 현재 제출본이다.
-- 붙인 문서가 없으면 행도 없다. 제출한 파일은 지울 수 없다 (RESTRICT). 지원을 지우면 이력과 함께 지워진다.
CREATE TABLE submitted_documents (
    status_history_id BIGINT      NOT NULL COMMENT '잠긴 순간의 상태 변경 기록',
    doc_type          VARCHAR(15) NOT NULL,
    stored_file_id    BIGINT      NOT NULL COMMENT '그때 붙어 있던 파일: 공고 안 최신 버전, 없으면 출발 버전',
    version_label     VARCHAR(50) NOT NULL COMMENT '예: 이력서 v2, 이력서 v2 → 공고 안 v3',
    PRIMARY KEY (status_history_id, doc_type),
    KEY idx_submitted_documents_file (stored_file_id),
    CONSTRAINT fk_submitted_documents_history FOREIGN KEY (status_history_id) REFERENCES application_status_histories (id) ON DELETE CASCADE,
    CONSTRAINT fk_submitted_documents_file FOREIGN KEY (stored_file_id) REFERENCES stored_files (id) ON DELETE RESTRICT,
    CONSTRAINT ck_submitted_documents_type CHECK (doc_type IN ('RESUME', 'PORTFOLIO', 'COVER_LETTER'))
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

CREATE TABLE schedules (
    id                BIGINT       NOT NULL AUTO_INCREMENT,
    application_id    BIGINT       NOT NULL COMMENT '지원과 상관없는 일정은 만들지 않음',
    status_history_id BIGINT       NOT NULL COMMENT '어느 진행 단계 줄 아래에 달리는지',
    kind              VARCHAR(15)  NOT NULL,
    title             VARCHAR(100) NOT NULL,
    schedule_date     DATE         NOT NULL,
    start_time        TIME         NULL,
    end_time          TIME         NULL,
    PRIMARY KEY (id),
    KEY idx_schedules_application_history (application_id, status_history_id),
    KEY idx_schedules_date (schedule_date),
    CONSTRAINT fk_schedules_application FOREIGN KEY (application_id) REFERENCES applications (id) ON DELETE CASCADE,
    -- 복합 FK: 일정이 달린 진행 단계 줄이 같은 지원의 것이어야 한다.
    CONSTRAINT fk_schedules_status_history FOREIGN KEY (application_id, status_history_id) REFERENCES application_status_histories (application_id, id) ON DELETE CASCADE,
    CONSTRAINT ck_schedules_kind CHECK (kind IN ('CODING_TEST', 'INTERVIEW', 'ETC')),
    CONSTRAINT ck_schedules_time CHECK (end_time IS NULL OR start_time IS NULL OR end_time >= start_time)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

-- ─────────────────────────── 추천 (AI 없이 계산) ───────────────────────────

CREATE TABLE recommendation_scores (
    user_id         BIGINT       NOT NULL,
    posting_id      BIGINT       NOT NULL,
    required_score  DECIMAL(5,2) NOT NULL COMMENT '60점 만점',
    preferred_score DECIMAL(5,2) NOT NULL COMMENT '25점 만점',
    talent_score    DECIMAL(5,2) NOT NULL COMMENT '15점 만점',
    total_score     DECIMAL(5,2) NOT NULL,
    is_recommended  BOOLEAN      NOT NULL COMMENT '기준 점수 이상 + 프로필 조건',
    calculated_at   DATETIME(6)  NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    notified_at     DATETIME(6)  NULL     COMMENT '추천 알림을 보낸 시각. 한 번 알린 공고는 다시 알리지 않음. 다시 계산할 때 UPDATE로 고쳐 값을 지킨다',
    PRIMARY KEY (user_id, posting_id),
    KEY idx_recommendation_scores_list (user_id, is_recommended, total_score),
    KEY idx_recommendation_scores_posting (posting_id),
    CONSTRAINT fk_recommendation_scores_user FOREIGN KEY (user_id) REFERENCES users (id) ON DELETE CASCADE,
    CONSTRAINT fk_recommendation_scores_posting FOREIGN KEY (posting_id) REFERENCES job_postings (id) ON DELETE CASCADE
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

CREATE TABLE recommendation_matches (
    user_id           BIGINT      NOT NULL,
    posting_id        BIGINT      NOT NULL,
    requirement_id    BIGINT      NOT NULL,
    matched           BOOLEAN     NOT NULL,
    found_in_doc_type VARCHAR(15) NULL COMMENT '어느 베이스 문서에서 찾았는지',
    PRIMARY KEY (user_id, posting_id, requirement_id),
    KEY idx_recommendation_matches_requirement (requirement_id),
    CONSTRAINT fk_recommendation_matches_score FOREIGN KEY (user_id, posting_id) REFERENCES recommendation_scores (user_id, posting_id) ON DELETE CASCADE,
    CONSTRAINT fk_recommendation_matches_requirement FOREIGN KEY (requirement_id) REFERENCES posting_requirements (id) ON DELETE CASCADE,
    CONSTRAINT ck_recommendation_matches_doc CHECK (found_in_doc_type IN ('RESUME', 'PORTFOLIO', 'COVER_LETTER'))
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

-- ─────────────────────────── 맞춤 서류 분석 (AI) ───────────────────────────

CREATE TABLE tailored_analyses (
    id                  BIGINT       NOT NULL AUTO_INCREMENT,
    user_id             BIGINT       NOT NULL,
    posting_id          BIGINT       NOT NULL,
    application_id      BIGINT       NULL     COMMENT '이 공고의 지원. 담기 전에 분석했으면 NULL이고, 지원을 생성할 때 채운다',
    bundle_key          CHAR(64)     NOT NULL COMMENT '공고 + 문서 버전 묶음의 해시. 결과 재사용 판단',
    status              VARCHAR(15)  NOT NULL,
    unavailable_reason  VARCHAR(255) NULL,
    required_match_rate DECIMAL(5,2) NULL,
    verdict             VARCHAR(15)  NULL,
    created_at          DATETIME(6)  NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    PRIMARY KEY (id),
    KEY idx_tailored_analyses_bundle (user_id, bundle_key, created_at),
    KEY idx_tailored_analyses_application (application_id),
    KEY idx_tailored_analyses_posting (posting_id),
    CONSTRAINT fk_tailored_analyses_user FOREIGN KEY (user_id) REFERENCES users (id) ON DELETE CASCADE,
    CONSTRAINT fk_tailored_analyses_posting FOREIGN KEY (posting_id) REFERENCES job_postings (id) ON DELETE CASCADE,
    CONSTRAINT fk_tailored_analyses_application FOREIGN KEY (application_id) REFERENCES applications (id) ON DELETE CASCADE,
    CONSTRAINT ck_tailored_analyses_status CHECK (status IN ('DONE', 'UNAVAILABLE')),
    CONSTRAINT ck_tailored_analyses_verdict CHECK (verdict IN ('GOOD', 'ALMOST', 'NEEDS_WORK'))
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

CREATE TABLE tailored_analysis_documents (
    analysis_id    BIGINT      NOT NULL,
    doc_type       VARCHAR(15) NOT NULL,
    stored_file_id BIGINT      NULL     COMMENT '파일을 지우면 NULL. 표시는 version_label로 남음',
    version_label  VARCHAR(50) NOT NULL COMMENT '예: 이력서 v3, 공고 안 v2',
    PRIMARY KEY (analysis_id, doc_type),
    KEY idx_ta_documents_file (stored_file_id),
    CONSTRAINT fk_ta_documents_analysis FOREIGN KEY (analysis_id) REFERENCES tailored_analyses (id) ON DELETE CASCADE,
    CONSTRAINT fk_ta_documents_file FOREIGN KEY (stored_file_id) REFERENCES stored_files (id) ON DELETE SET NULL,
    CONSTRAINT ck_ta_documents_type CHECK (doc_type IN ('RESUME', 'PORTFOLIO', 'COVER_LETTER'))
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

CREATE TABLE tailored_analysis_items (
    id                BIGINT      NOT NULL AUTO_INCREMENT,
    analysis_id       BIGINT      NOT NULL,
    requirement_id    BIGINT      NULL COMMENT '공고 요건을 다시 정리하면 NULL이 됨. 원문은 posting_quote에 남음',
    requirement_kind  VARCHAR(10) NOT NULL,
    result            VARCHAR(20) NOT NULL,
    posting_quote     TEXT        NULL,
    document_quote    TEXT        NULL,
    evidence_doc_type VARCHAR(15) NULL,
    suggestion        TEXT        NULL COMMENT '보완 제안',
    suggest_doc_type  VARCHAR(15) NULL COMMENT '고치면 좋은 문서',
    PRIMARY KEY (id),
    KEY idx_ta_items_analysis (analysis_id),
    KEY idx_ta_items_requirement (requirement_id),
    CONSTRAINT fk_ta_items_analysis FOREIGN KEY (analysis_id) REFERENCES tailored_analyses (id) ON DELETE CASCADE,
    CONSTRAINT fk_ta_items_requirement FOREIGN KEY (requirement_id) REFERENCES posting_requirements (id) ON DELETE SET NULL,
    CONSTRAINT ck_ta_items_kind CHECK (requirement_kind IN ('REQUIRED', 'PREFERRED', 'TALENT')),
    CONSTRAINT ck_ta_items_result CHECK (result IN ('CONFIRMED', 'NEEDS_CHECK', 'NOT_FOUND', 'HARD_TO_CONFIRM'))
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

-- AI를 부를 때마다 한 줄. 하루 사용 횟수, 실패율, 토큰 비용, 걸린 시간을 여기서 본다.
-- 정의서의 AI 호출은 셋이다: BASE_REVIEW(이력서로 채우기, 베이스 문서 읽기), ANALYSIS(맞춤 분석),
-- REQUIREMENT(공고 요건 정리: 공고를 처음 저장할 때, 재수집으로 내용이 바뀌었을 때).
-- 저장된 결과를 돌려줄 때(같은 버전 재검토, 같은 묶음 결과 다시 보기)는 AI를 부르지 않으므로 행이 없다.
-- 프롬프트, AI 응답 원문, 문서 내용은 남기지 않는다.
-- user_id가 NULL인 행은 탈퇴한 사용자의 기록이거나(익명화, 비용 통계 유지) 서버가 부른 수집 공고 요건 정리다.
CREATE TABLE ai_call_logs (
    id                  BIGINT      NOT NULL AUTO_INCREMENT,
    user_id             BIGINT      NULL     COMMENT '탈퇴하면 NULL. 수집 공고 요건 정리도 NULL, 가져온 공고는 가져온 사람',
    call_type           VARCHAR(15) NOT NULL COMMENT 'BASE_REVIEW: 정형화, 하루 3회 / ANALYSIS: 맞춤 분석, 하루 5회 / REQUIREMENT: 공고 요건 정리, 한도 없음',
    document_version_id BIGINT      NULL     COMMENT '정형화한 버전. 버전을 지우면 NULL',
    posting_id          BIGINT      NULL     COMMENT '분석하거나 요건을 정리한 공고. 공고가 지워지면 NULL',
    result              VARCHAR(10) NOT NULL,
    counted             BOOLEAN     NOT NULL COMMENT '사용 횟수에 넣었는지. 실패와 첫 베이스는 FALSE',
    error_code          VARCHAR(50) NULL     COMMENT '실패 이유 (시간 초과, 응답 형식 오류 …)',
    model               VARCHAR(50) NULL,
    input_tokens        INT         NULL,
    output_tokens       INT         NULL,
    started_at          DATETIME(6) NOT NULL,
    finished_at         DATETIME(6) NOT NULL,
    PRIMARY KEY (id),
    KEY idx_ai_call_logs_usage (user_id, call_type, counted, started_at),
    KEY idx_ai_call_logs_version (document_version_id),
    KEY idx_ai_call_logs_posting (posting_id),
    CONSTRAINT fk_ai_call_logs_user FOREIGN KEY (user_id) REFERENCES users (id) ON DELETE SET NULL,
    CONSTRAINT fk_ai_call_logs_version FOREIGN KEY (document_version_id) REFERENCES document_versions (id) ON DELETE SET NULL,
    CONSTRAINT fk_ai_call_logs_posting FOREIGN KEY (posting_id) REFERENCES job_postings (id) ON DELETE SET NULL,
    CONSTRAINT ck_ai_call_logs_type CHECK (call_type IN ('BASE_REVIEW', 'ANALYSIS', 'REQUIREMENT')),
    CONSTRAINT ck_ai_call_logs_result CHECK (result IN ('SUCCESS', 'FAILED')),
    CONSTRAINT ck_ai_call_logs_counted CHECK (result = 'SUCCESS' OR counted = FALSE),
    CONSTRAINT ck_ai_call_logs_requirement CHECK (call_type <> 'REQUIREMENT' OR counted = FALSE),
    CONSTRAINT ck_ai_call_logs_tokens CHECK (input_tokens >= 0 AND output_tokens >= 0),
    CONSTRAINT ck_ai_call_logs_time CHECK (finished_at >= started_at)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

-- ─────────────────────────── 알림 ───────────────────────────

CREATE TABLE notification_settings (
    user_id           BIGINT  NOT NULL,
    web_enabled       BOOLEAN NOT NULL DEFAULT TRUE,
    recommend_enabled BOOLEAN NOT NULL COMMENT '처음 값은 [선택] 약관 동의 값',
    PRIMARY KEY (user_id),
    CONSTRAINT fk_notification_settings_user FOREIGN KEY (user_id) REFERENCES users (id) ON DELETE CASCADE
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

CREATE TABLE notification_timings (
    user_id     BIGINT      NOT NULL,
    kind        VARCHAR(10) NOT NULL,
    days_before INT         NOT NULL COMMENT '처음 값은 둘 다 3일 전',
    PRIMARY KEY (user_id, kind, days_before),
    CONSTRAINT fk_notification_timings_user FOREIGN KEY (user_id) REFERENCES users (id) ON DELETE CASCADE,
    CONSTRAINT ck_notification_timings_kind CHECK (kind IN ('SCHEDULE', 'DEADLINE')),
    CONSTRAINT ck_notification_timings_days CHECK (days_before IN (0, 1, 3, 7))
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

CREATE TABLE notifications (
    id              BIGINT       NOT NULL AUTO_INCREMENT,
    user_id         BIGINT       NOT NULL,
    type            VARCHAR(20)  NOT NULL,
    title           VARCHAR(200) NOT NULL,
    body            VARCHAR(500) NULL,
    application_id  BIGINT       NULL,
    recommend_count INT          NULL COMMENT '새 추천 공고 N개',
    read_at         DATETIME(6)  NULL,
    created_at      DATETIME(6)  NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    PRIMARY KEY (id),
    KEY idx_notifications_user (user_id, read_at, created_at),
    KEY idx_notifications_application (application_id),
    CONSTRAINT fk_notifications_user FOREIGN KEY (user_id) REFERENCES users (id) ON DELETE CASCADE,
    CONSTRAINT fk_notifications_application FOREIGN KEY (application_id) REFERENCES applications (id) ON DELETE CASCADE,
    CONSTRAINT ck_notifications_type CHECK (type IN ('SCHEDULE', 'DEADLINE', 'RECOMMEND', 'POSTING_CHANGED'))
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;
