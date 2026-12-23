-- 시험용 공고. local 프로필로 서버를 켤 때 PostingSeeder 가 실행한다. Flyway 마이그레이션이 아니다.
--
-- 회사와 글은 모두 지어낸 것이다. 실제 회사의 공고를 옮겨 적지 않는다.
-- 다시 실행해도 공고가 늘지 않는다. 이미 있는 공고는 날짜와 상태만 오늘 기준으로 새로 맞추고, 지역과 요건은 덮지 않는다.
-- 기술, 지역, 꼬리표는 이름으로 찾아 있을 때만 잇는다. 목록에 새로 넣지 않는다. 나중에 목록이 생기면 다음 실행 때 이어진다.

-- 1. 회사
INSERT INTO companies (name, company_size)
SELECT v.name, v.company_size
FROM (VALUES
    ROW('[시험] 푸른잎소프트', 'STARTUP'),
    ROW('[시험] 한결데이터', 'MID'),
    ROW('[시험] 바른숫자회계', 'SMALL'),
    ROW('[시험] 그림달디자인', 'STARTUP'),
    ROW('[시험] 온누리유통', 'LARGE'),
    ROW('[시험] 새봄병원', 'MID'),
    ROW('[시험] 튼튼정밀', 'MID'),
    ROW('[시험] 맛있는식품', 'LARGE'),
    ROW('[시험] 노스브릿지코리아', 'FOREIGN'),
    ROW('[시험] 하늘건축', NULL)
) AS v (name, company_size)
WHERE NOT EXISTS (SELECT 1 FROM companies c WHERE c.name = v.name);

-- 2. 공고
-- deadline_in: 오늘부터 며칠 뒤가 마감인지. NULL 이면 상시 채용
-- collected_ago: 며칠 전에 처음 수집했는지
-- removed_ago: 며칠 전에 원문이 내려갔는지. NULL 이면 그대로 있음
-- 직무는 지금 목록에 맞는 값이 있을 때만 적는다. 모든 직군을 담는 목록이 정해지면 채운다.
-- @last_posting_id: 이번 실행에서 새로 생긴 공고를 4번에서 가려내는 데 쓴다.
SET @last_posting_id = (SELECT COALESCE(MAX(id), 0) FROM job_postings);

INSERT INTO job_postings (company_id, source_type, title, job_category, experience, min_career_years, max_career_years,
                          deadline, region_id, source_url, description, content_hash, status, source_removed_at,
                          requirement_status, first_collected_at)
SELECT new.*
FROM (
    SELECT (SELECT MIN(c.id) FROM companies c WHERE c.name = v.company) AS company_id,
           'CRAWLED' AS source_type,
           v.title, v.job_category, v.experience, v.min_years, v.max_years,
           CURDATE() + INTERVAL v.deadline_in DAY AS deadline,
           (SELECT r.id FROM regions r WHERE r.name = v.region) AS region_id,
           CONCAT('https://example.com/jobs/seed-', LPAD(v.no, 2, '0')) AS source_url,
           v.description,
           SHA2(v.description, 256) AS content_hash,
           v.status,
           NOW(6) - INTERVAL v.removed_ago DAY AS source_removed_at,
           v.requirement_status,
           NOW(6) - INTERVAL v.collected_ago DAY AS first_collected_at
    FROM (VALUES
        -- 개발
        ROW(1, '[시험] 푸른잎소프트', '백엔드 개발자', 'BACKEND', '경력 3년 이상', 3, NULL, 14, 0, '서울', 'OPEN', NULL, 'DONE',
            '예약 서비스의 서버를 만듭니다.\n\n자격 요건\n- 서버 개발 경력 3년 이상\n- Java, Spring Boot, MySQL을 모두 써 본 분\n\n우대 사항\n- Docker 또는 Kubernetes로 배포해 본 분\n\n이런 분과 일하고 싶어요\n- 문제의 원인을 끝까지 찾는 분'),
        ROW(2, '[시험] 푸른잎소프트', '프론트엔드 개발자 (신입)', 'FRONTEND', '신입', 0, 0, 7, 1, '원격', 'OPEN', NULL, 'DONE',
            '예약 화면을 만듭니다.\n\n자격 요건\n- React 또는 TypeScript로 화면을 만들어 본 분\n\n이런 분과 일하고 싶어요\n- 배우는 것을 즐기는 분'),
        ROW(3, '[시험] 한결데이터', '데이터 분석가', 'DATA', '경력 5년 이하', 0, 5, NULL, 5, '서울', 'OPEN', NULL, 'DONE',
            '쇼핑 데이터를 분석합니다.\n\n자격 요건\n- 경력 5년 이하\n- SQL과 Python을 모두 쓰는 분\n- 학사 이상\n\n우대 사항\n- 분석 결과를 발표해 본 분'),
        ROW(4, '[시험] 한결데이터', '클라우드 인프라 엔지니어', 'INFRA', '경력 3~5년', 3, 5, 21, 10, '경기', 'OPEN', NULL, 'PENDING',
            '서비스가 멈추지 않게 서버를 돌봅니다.\n\n자격 요건\n- 인프라 운영 경력 3년 이상 5년 이하\n- AWS를 써 본 분\n\n우대 사항\n- 밤에 생긴 장애를 처리해 본 분'),
        ROW(5, '[시험] 노스브릿지코리아', '모바일 앱 개발자', 'MOBILE', '경력 무관', NULL, NULL, -3, 30, '서울', 'OPEN', NULL, 'DONE',
            '배송 확인 앱을 만듭니다.\n\n자격 요건\n- Kotlin 또는 Swift로 앱을 출시해 본 분\n\n우대 사항\n- 영어로 회의할 수 있는 분'),
        -- 회계, 사무
        ROW(6, '[시험] 바른숫자회계', '회계 담당자', NULL, '신입, 경력', 0, NULL, 10, 0, '서울', 'OPEN', NULL, 'DONE',
            '여러 회사의 장부를 정리합니다.\n\n자격 요건\n- 전산회계 1급 자격증이 있는 분\n- Excel로 표를 정리할 수 있는 분\n\n우대 사항\n- 회계 관련 전공\n\n이런 분과 일하고 싶어요\n- 동료와 자주 이야기하며 일하는 분'),
        ROW(7, '[시험] 바른숫자회계', '세무 신고 담당자', NULL, '경력 3년 이상', 3, NULL, 0, 6, '부산', 'OPEN', NULL, 'DONE',
            '부가가치세와 법인세 신고를 맡습니다.\n\n자격 요건\n- 세무 신고 경력 3년 이상\n- 전문학사 이상\n\n우대 사항\n- 세무사 사무소에서 일해 본 분'),
        ROW(8, '[시험] 온누리유통', '총무 담당자', NULL, '경력 무관', NULL, NULL, NULL, 40, '대전', 'OPEN', NULL, 'DONE',
            '사무실과 비품을 관리합니다. 자세한 조건은 면접에서 이야기합니다.'),
        ROW(9, '[시험] 노스브릿지코리아', '인사 담당자', NULL, '경력 5년 이하', 0, 5, 5, 2, '서울', 'OPEN', NULL, 'PENDING',
            '채용과 신입 교육을 맡습니다.\n\n자격 요건\n- 인사 업무 경력 5년 이하\n- 영어로 메일을 쓸 수 있는 분\n\n우대 사항\n- 교육을 직접 진행해 본 분'),
        -- 디자인
        ROW(10, '[시험] 그림달디자인', '브랜드 디자이너', NULL, '경력 3년 이상', 3, NULL, 12, 1, '서울', 'OPEN', NULL, 'DONE',
            '작은 가게의 로고와 포장을 디자인합니다.\n\n자격 요건\n- 디자인 경력 3년 이상\n- Photoshop과 Illustrator를 모두 쓰는 분\n- 포트폴리오를 낼 수 있는 분\n\n이런 분과 일하고 싶어요\n- 먼저 제안하는 분'),
        ROW(11, '[시험] 그림달디자인', '화면 디자이너 (신입)', NULL, '신입', 0, 0, 3, 0, '원격', 'OPEN', NULL, 'DONE',
            '앱과 웹 화면을 디자인합니다.\n\n자격 요건\n- Figma를 쓰는 분\n\n우대 사항\n- 개발자와 함께 일해 본 분'),
        ROW(12, '[시험] 온누리유통', '매장 진열 디자이너', NULL, NULL, NULL, NULL, 20, 4, '경기', 'OPEN', NULL, 'PENDING', NULL),
        -- 영업, 마케팅, 고객 상담
        ROW(13, '[시험] 맛있는식품', '식품 영업 담당자', NULL, '신입, 경력', 0, NULL, 9, 3, '대구', 'OPEN', NULL, 'DONE',
            '마트와 식당에 우리 식품을 소개합니다.\n\n자격 요건\n- 1종 보통 운전면허가 있는 분\n\n우대 사항\n- 거래처를 관리해 본 분\n\n이런 분과 일하고 싶어요\n- 스스로 목표를 세우는 분'),
        ROW(14, '[시험] 온누리유통', '온라인 마케팅 담당자', NULL, '경력 3년 이상', 3, NULL, -10, 45, '서울', 'OPEN', NULL, 'DONE',
            '온라인 광고를 기획하고 결과를 살핍니다.\n\n자격 요건\n- 마케팅 경력 3년 이상\n- 광고 결과를 숫자로 설명할 수 있는 분'),
        ROW(15, '[시험] 노스브릿지코리아', '해외 영업 담당자', NULL, '경력 3~7년', 3, 7, 30, 8, '서울', 'OPEN', NULL, 'FAILED',
            '해외 거래처를 찾고 계약을 맺습니다.\n\n자격 요건\n- 해외 영업 경력 3년 이상 7년 이하\n- 영어로 협상할 수 있는 분\n\n우대 사항\n- 일본어를 하는 분'),
        ROW(16, '[시험] 온누리유통', '고객 상담원', NULL, '경력 무관', NULL, NULL, NULL, 2, '인천', 'OPEN', NULL, 'DONE',
            '전화와 채팅으로 고객을 돕습니다.\n\n자격 요건\n- 주말 교대 근무가 가능한 분\n\n이런 분과 일하고 싶어요\n- 고객의 불편을 풀어 주는 분'),
        -- 의료, 복지
        ROW(17, '[시험] 새봄병원', '병동 간호사', NULL, '신입, 경력', 0, NULL, 15, 0, '서울', 'OPEN', NULL, 'DONE',
            '내과 병동에서 환자를 돌봅니다.\n\n자격 요건\n- 간호사 면허가 있는 분\n- 3교대 근무가 가능한 분\n\n우대 사항\n- 병동에서 1년 이상 일한 분\n\n이런 분과 일하고 싶어요\n- 동료와 손발을 맞추는 분'),
        ROW(18, '[시험] 새봄병원', '물리치료사', NULL, '경력 5년 이하', 0, 5, 6, 12, '경기', 'OPEN', NULL, 'DONE',
            '수술 뒤 회복을 돕습니다.\n\n자격 요건\n- 물리치료사 면허가 있는 분'),
        ROW(19, '[시험] 새봄병원', '사회복지사', NULL, NULL, NULL, NULL, NULL, 1, '서울', 'OPEN', NULL, 'PENDING', NULL),
        -- 생산, 품질, 물류
        ROW(20, '[시험] 튼튼정밀', '생산 설비 담당자', NULL, '신입', 0, 0, 18, 5, '경기', 'OPEN', NULL, 'DONE',
            '부품을 만드는 기계를 다룹니다.\n\n자격 요건\n- 고등학교 졸업 이상\n- 2교대 근무가 가능한 분\n\n우대 사항\n- 기계나 전기 관련 자격증이 있는 분'),
        ROW(21, '[시험] 맛있는식품', '품질 관리 담당자', NULL, '경력 3년 이상', 3, NULL, 11, 9, '대전', 'OPEN', NULL, 'DONE',
            '식품이 안전하게 만들어지는지 확인합니다.\n\n자격 요건\n- 식품 품질 관리 경력 3년 이상\n- 식품 관련 전공 학사 이상\n\n우대 사항\n- HACCP 서류를 써 본 분'),
        ROW(22, '[시험] 온누리유통', '물류 창고 담당자', NULL, '신입, 경력', 0, NULL, 4, 3, '인천', 'CLOSED', 1, 'DONE',
            '물건을 받고 내보냅니다.\n\n자격 요건\n- 지게차를 운전할 수 있는 분'),
        ROW(23, '[시험] 튼튼정밀', '기계 설계 담당자', NULL, '경력 5~10년', 5, 10, 25, 7, '부산', 'OPEN', NULL, 'FAILED',
            '새 부품을 설계합니다.\n\n자격 요건\n- 기계 설계 경력 5년 이상 10년 이하\n- AutoCAD를 쓰는 분'),
        -- 건설, 교육, 연구
        ROW(24, '[시험] 하늘건축', '건축 현장 관리자', NULL, '경력 3년 이상', 3, NULL, 16, 2, '대구', 'OPEN', NULL, 'DONE',
            '작은 건물의 공사를 관리합니다.\n\n자격 요건\n- 현장 경력 3년 이상\n- AutoCAD 도면을 읽고 고칠 수 있는 분\n\n우대 사항\n- 건축기사 자격증이 있는 분'),
        ROW(25, '[시험] 새봄병원', '의료 연구원', NULL, '경력 무관', NULL, NULL, 28, 0, '서울', 'OPEN', NULL, 'DONE',
            '새 치료 방법을 연구합니다.\n\n자격 요건\n- 석사 이상\n- 논문을 영어로 쓸 수 있는 분\n\n우대 사항\n- 박사 학위가 있는 분'),
        ROW(26, '[시험] 맛있는식품', '사내 교육 강사', NULL, '경력 무관', NULL, NULL, 1, 20, '원격', 'OPEN', NULL, 'DONE',
            '매장 직원에게 위생과 응대를 가르칩니다.\n\n우대 사항\n- 여러 사람 앞에서 가르쳐 본 분')
    ) AS v (no, company, title, job_category, experience, min_years, max_years, deadline_in, collected_ago, region,
            status, removed_ago, requirement_status, description)
) AS new
ON DUPLICATE KEY UPDATE
    deadline = new.deadline,
    first_collected_at = new.first_collected_at,
    status = new.status,
    source_removed_at = new.source_removed_at,
    region_id = COALESCE(job_postings.region_id, new.region_id);

-- 3. 공고에 필요한 기술
INSERT INTO job_posting_skills (posting_id, skill_id)
SELECT p.id, s.id
FROM (VALUES
    ROW(1, 'Java'), ROW(1, 'Spring Boot'), ROW(1, 'MySQL'), ROW(1, 'Docker'), ROW(1, 'Kubernetes'),
    ROW(2, 'React'), ROW(2, 'TypeScript'),
    ROW(3, 'SQL'), ROW(3, 'Python'),
    ROW(4, 'AWS'),
    ROW(5, 'Kotlin'), ROW(5, 'Swift'),
    ROW(6, 'Excel'),
    ROW(10, 'Photoshop'), ROW(10, 'Illustrator'),
    ROW(11, 'Figma'),
    ROW(23, 'AutoCAD'),
    ROW(24, 'AutoCAD')
) AS v (no, skill)
JOIN job_postings p ON p.source_url = CONCAT('https://example.com/jobs/seed-', LPAD(v.no, 2, '0')) AND p.owner_user_id IS NULL
JOIN skills s ON s.name = v.skill
WHERE NOT EXISTS (SELECT 1 FROM job_posting_skills x WHERE x.posting_id = p.id AND x.skill_id = s.id);

-- 4. 요건. 이번에 새로 생긴 공고에만 넣는다. 이미 있던 공고는 요건이 0개로 정리된 것일 수도 있어 건드리지 않는다.
-- 요건이 없는 공고: 4, 9 (PENDING), 12, 19 (본문 없음), 15, 23 (FAILED), 8 (정리했지만 요건이 없음)
INSERT INTO posting_requirements (posting_id, kind, content, match_mode, min_career_years, min_education, sort_order)
SELECT p.id, v.kind, v.content, v.match_mode, v.min_years, v.min_education, v.sort_order
FROM (VALUES
    ROW(1, 0, 'REQUIRED', '서버 개발 경력 3년 이상', NULL, 3, NULL),
    ROW(1, 1, 'REQUIRED', 'Java, Spring Boot, MySQL을 모두 써 본 분', 'ALL', NULL, NULL),
    ROW(1, 2, 'PREFERRED', 'Docker 또는 Kubernetes로 배포해 본 분', 'ANY', NULL, NULL),
    ROW(1, 3, 'TALENT', '문제의 원인을 끝까지 찾는 분', NULL, NULL, NULL),
    ROW(2, 0, 'REQUIRED', 'React 또는 TypeScript로 화면을 만들어 본 분', 'ANY', NULL, NULL),
    ROW(2, 1, 'TALENT', '배우는 것을 즐기는 분', NULL, NULL, NULL),
    ROW(3, 0, 'REQUIRED', 'SQL과 Python을 모두 쓰는 분', 'ALL', NULL, NULL),
    ROW(3, 1, 'REQUIRED', '학사 이상', NULL, NULL, 'BACHELOR'),
    ROW(3, 2, 'PREFERRED', '분석 결과를 발표해 본 분', NULL, NULL, NULL),
    ROW(5, 0, 'REQUIRED', 'Kotlin 또는 Swift로 앱을 출시해 본 분', 'ANY', NULL, NULL),
    ROW(5, 1, 'PREFERRED', '영어로 회의할 수 있는 분', NULL, NULL, NULL),
    ROW(6, 0, 'REQUIRED', '전산회계 1급 자격증이 있는 분', NULL, NULL, NULL),
    ROW(6, 1, 'REQUIRED', 'Excel로 표를 정리할 수 있는 분', 'ALL', NULL, NULL),
    ROW(6, 2, 'PREFERRED', '회계 관련 전공', NULL, NULL, NULL),
    ROW(6, 3, 'TALENT', '동료와 자주 이야기하며 일하는 분', NULL, NULL, NULL),
    ROW(7, 0, 'REQUIRED', '세무 신고 경력 3년 이상', NULL, 3, NULL),
    ROW(7, 1, 'REQUIRED', '전문학사 이상', NULL, NULL, 'ASSOCIATE'),
    ROW(7, 2, 'PREFERRED', '세무사 사무소에서 일해 본 분', NULL, NULL, NULL),
    ROW(10, 0, 'REQUIRED', '디자인 경력 3년 이상', NULL, 3, NULL),
    ROW(10, 1, 'REQUIRED', 'Photoshop과 Illustrator를 모두 쓰는 분', 'ALL', NULL, NULL),
    ROW(10, 2, 'REQUIRED', '포트폴리오를 낼 수 있는 분', NULL, NULL, NULL),
    ROW(10, 3, 'TALENT', '먼저 제안하는 분', NULL, NULL, NULL),
    ROW(11, 0, 'REQUIRED', 'Figma를 쓰는 분', 'ALL', NULL, NULL),
    ROW(11, 1, 'PREFERRED', '개발자와 함께 일해 본 분', NULL, NULL, NULL),
    ROW(13, 0, 'REQUIRED', '1종 보통 운전면허가 있는 분', NULL, NULL, NULL),
    ROW(13, 1, 'PREFERRED', '거래처를 관리해 본 분', NULL, NULL, NULL),
    ROW(13, 2, 'TALENT', '스스로 목표를 세우는 분', NULL, NULL, NULL),
    ROW(14, 0, 'REQUIRED', '마케팅 경력 3년 이상', NULL, 3, NULL),
    ROW(14, 1, 'REQUIRED', '광고 결과를 숫자로 설명할 수 있는 분', NULL, NULL, NULL),
    ROW(16, 0, 'REQUIRED', '주말 교대 근무가 가능한 분', NULL, NULL, NULL),
    ROW(16, 1, 'TALENT', '고객의 불편을 풀어 주는 분', NULL, NULL, NULL),
    ROW(17, 0, 'REQUIRED', '간호사 면허가 있는 분', NULL, NULL, NULL),
    ROW(17, 1, 'REQUIRED', '3교대 근무가 가능한 분', NULL, NULL, NULL),
    ROW(17, 2, 'PREFERRED', '병동에서 1년 이상 일한 분', NULL, 1, NULL),
    ROW(17, 3, 'TALENT', '동료와 손발을 맞추는 분', NULL, NULL, NULL),
    ROW(18, 0, 'REQUIRED', '물리치료사 면허가 있는 분', NULL, NULL, NULL),
    ROW(20, 0, 'REQUIRED', '고등학교 졸업 이상', NULL, NULL, 'HIGH'),
    ROW(20, 1, 'REQUIRED', '2교대 근무가 가능한 분', NULL, NULL, NULL),
    ROW(20, 2, 'PREFERRED', '기계나 전기 관련 자격증이 있는 분', NULL, NULL, NULL),
    ROW(21, 0, 'REQUIRED', '식품 품질 관리 경력 3년 이상', NULL, 3, NULL),
    ROW(21, 1, 'REQUIRED', '식품 관련 전공 학사 이상', NULL, NULL, 'BACHELOR'),
    ROW(21, 2, 'PREFERRED', 'HACCP 서류를 써 본 분', NULL, NULL, NULL),
    ROW(22, 0, 'REQUIRED', '지게차를 운전할 수 있는 분', NULL, NULL, NULL),
    ROW(24, 0, 'REQUIRED', '현장 경력 3년 이상', NULL, 3, NULL),
    ROW(24, 1, 'REQUIRED', 'AutoCAD 도면을 읽고 고칠 수 있는 분', 'ALL', NULL, NULL),
    ROW(24, 2, 'PREFERRED', '건축기사 자격증이 있는 분', NULL, NULL, NULL),
    ROW(25, 0, 'REQUIRED', '석사 이상', NULL, NULL, 'MASTER'),
    ROW(25, 1, 'REQUIRED', '논문을 영어로 쓸 수 있는 분', NULL, NULL, NULL),
    ROW(25, 2, 'PREFERRED', '박사 학위가 있는 분', NULL, NULL, 'DOCTOR'),
    ROW(26, 0, 'PREFERRED', '여러 사람 앞에서 가르쳐 본 분', NULL, NULL, NULL)
) AS v (no, sort_order, kind, content, match_mode, min_years, min_education)
JOIN job_postings p ON p.source_url = CONCAT('https://example.com/jobs/seed-', LPAD(v.no, 2, '0')) AND p.owner_user_id IS NULL
WHERE p.id > @last_posting_id;

-- 5. 요건별 기술. 글이 그대로인 요건에만 잇는다.
INSERT INTO posting_requirement_skills (requirement_id, skill_id)
SELECT r.id, s.id
FROM (VALUES
    ROW(1, 'Java, Spring Boot, MySQL을 모두 써 본 분', 'Java'),
    ROW(1, 'Java, Spring Boot, MySQL을 모두 써 본 분', 'Spring Boot'),
    ROW(1, 'Java, Spring Boot, MySQL을 모두 써 본 분', 'MySQL'),
    ROW(1, 'Docker 또는 Kubernetes로 배포해 본 분', 'Docker'),
    ROW(1, 'Docker 또는 Kubernetes로 배포해 본 분', 'Kubernetes'),
    ROW(2, 'React 또는 TypeScript로 화면을 만들어 본 분', 'React'),
    ROW(2, 'React 또는 TypeScript로 화면을 만들어 본 분', 'TypeScript'),
    ROW(3, 'SQL과 Python을 모두 쓰는 분', 'SQL'),
    ROW(3, 'SQL과 Python을 모두 쓰는 분', 'Python'),
    ROW(5, 'Kotlin 또는 Swift로 앱을 출시해 본 분', 'Kotlin'),
    ROW(5, 'Kotlin 또는 Swift로 앱을 출시해 본 분', 'Swift'),
    ROW(6, 'Excel로 표를 정리할 수 있는 분', 'Excel'),
    ROW(10, 'Photoshop과 Illustrator를 모두 쓰는 분', 'Photoshop'),
    ROW(10, 'Photoshop과 Illustrator를 모두 쓰는 분', 'Illustrator'),
    ROW(11, 'Figma를 쓰는 분', 'Figma'),
    ROW(24, 'AutoCAD 도면을 읽고 고칠 수 있는 분', 'AutoCAD')
) AS v (no, content, skill)
JOIN job_postings p ON p.source_url = CONCAT('https://example.com/jobs/seed-', LPAD(v.no, 2, '0')) AND p.owner_user_id IS NULL
JOIN posting_requirements r ON r.posting_id = p.id AND r.content = v.content
JOIN skills s ON s.name = v.skill
WHERE NOT EXISTS (SELECT 1 FROM posting_requirement_skills x WHERE x.requirement_id = r.id AND x.skill_id = s.id);

-- 6. 인재상 꼬리표. 16번의 인재상은 맞는 꼬리표가 없는 경우로 남긴다.
UPDATE posting_requirements r
JOIN job_postings p ON p.id = r.posting_id AND p.owner_user_id IS NULL
JOIN (VALUES
    ROW(1, '문제의 원인을 끝까지 찾는 분', '문제 해결'),
    ROW(2, '배우는 것을 즐기는 분', '성장'),
    ROW(6, '동료와 자주 이야기하며 일하는 분', '협업'),
    ROW(10, '먼저 제안하는 분', '주도성'),
    ROW(13, '스스로 목표를 세우는 분', '주도성'),
    ROW(17, '동료와 손발을 맞추는 분', '협업')
) AS v (no, content, tag) ON p.source_url = CONCAT('https://example.com/jobs/seed-', LPAD(v.no, 2, '0')) AND r.content = v.content
JOIN talent_tags t ON t.name = v.tag
SET r.talent_tag_id = t.id
WHERE r.kind = 'TALENT' AND r.talent_tag_id IS NULL;
