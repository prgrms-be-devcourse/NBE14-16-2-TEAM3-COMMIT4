-- 급 없이 적은 자격증 이름은 가장 낮은 급으로 본다 (CM4-71). 이미 있는 다른 이름은 그대로 둔다.
INSERT INTO skill_aliases (alias, skill_id)
SELECT v.alias, s.id
FROM (VALUES
    ROW('컴활', '컴퓨터활용능력 2급'),
    ROW('컴퓨터활용능력', '컴퓨터활용능력 2급'),
    ROW('전산세무', '전산세무 2급'),
    ROW('전산회계', '전산회계 2급'),
    ROW('운전면허', '2종 보통 운전면허'),
    ROW('자동차 운전면허', '2종 보통 운전면허'),
    ROW('운전면허증', '2종 보통 운전면허'),
    ROW('사회복지사', '사회복지사 2급'),
    ROW('사회복지사 자격증', '사회복지사 2급'),
    ROW('직업상담사', '직업상담사 2급'),
    ROW('생활스포츠지도사', '생활스포츠지도사 2급')
) AS v (alias, name)
JOIN skills s ON s.name = v.name
ON DUPLICATE KEY UPDATE skill_id = skill_aliases.skill_id;
