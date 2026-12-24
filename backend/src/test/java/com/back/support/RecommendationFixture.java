package com.back.support;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;

/** 추천 점수 테스트의 준비물. 계산은 자기 트랜잭션에서 돌아서 넣은 것을 기억해 두었다가 직접 지운다. */
public class RecommendationFixture {

    private final JdbcTemplate jdbc;
    private final List<Long> postingIds = new ArrayList<>();
    private final List<Long> companyIds = new ArrayList<>();
    private final List<Long> userIds = new ArrayList<>();

    public RecommendationFixture(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public long user() {
        long id = insert(
                "insert into users (email, nickname) values (?, '추천테스트')",
                "recommendation-" + UUID.randomUUID() + "@example.com");
        userIds.add(id);
        return id;
    }

    public void profile(long userId, Integer careerYears, String... skills) {
        jdbc.update("insert into career_profiles (user_id, career_years) values (?, ?)", userId, careerYears);
        for (String skill : skills) {
            jdbc.update(
                    "insert into career_profile_skills (user_id, skill_id) select ?, id from skills where name = ?",
                    userId,
                    skill);
        }
    }

    /** 검토 결과가 있는 베이스 문서를 만들고 검토 결과 id 를 준다. */
    public long base(long userId, String docType, String... skills) {
        long file = insert(
                "insert into stored_files (user_id, storage_key, original_name, size_bytes, mime_type, extract_status)"
                        + " values (?, ?, 'a.pdf', 1, 'application/pdf', 'SUCCESS')",
                userId,
                UUID.randomUUID().toString());
        long document = insert("insert into documents (user_id, doc_type, name) values (?, ?, '문서')", userId, docType);
        long version = insert(
                "insert into document_versions (document_id, version_no, stored_file_id) values (?, 1, ?)",
                document,
                file);
        long review =
                insert("insert into normalized_documents (document_version_id, method) values (?, 'MANUAL')", version);
        for (String skill : skills) {
            jdbc.update(
                    "insert into normalized_document_skills (normalized_document_id, skill_id, origin)"
                            + " select ?, id, 'USER' from skills where name = ?",
                    review,
                    skill);
        }
        jdbc.update(
                "insert into base_documents (user_id, doc_type, document_version_id) values (?, ?, ?)",
                userId,
                docType,
                version);
        return review;
    }

    /** 요건 정리를 마친 수집 공고. */
    public long posting() {
        return posting(null);
    }

    /** ownerUserId 가 있으면 그 회원이 가져온 공고다. */
    public long posting(Long ownerUserId) {
        long company = insert("insert into companies (name) values ('추천테스트회사')");
        companyIds.add(company);
        long id = insert(
                "insert into job_postings (company_id, owner_user_id, source_type, title, source_url,"
                        + " requirement_status) values (?, ?, ?, '추천 시험 공고', ?, 'DONE')",
                company,
                ownerUserId,
                ownerUserId == null ? "CRAWLED" : "USER",
                "https://example.com/recommendation/" + UUID.randomUUID());
        postingIds.add(id);
        return id;
    }

    /** 테스트가 따로 만든 공고를 지울 목록에 넣는다. */
    public void remember(long postingId) {
        postingIds.add(postingId);
        companyIds.add(jdbc.queryForObject("select company_id from job_postings where id = ?", Long.class, postingId));
    }

    /** 스킬이 없으면 아무 기준도 없는 요건이다. */
    public long requirement(long postingId, String kind, String... skills) {
        long id = insert(
                "insert into posting_requirements (posting_id, kind, content, match_mode) values (?, ?, '요건', ?)",
                postingId,
                kind,
                skills.length == 0 ? null : "ANY");
        for (String skill : skills) {
            jdbc.update(
                    "insert into posting_requirement_skills (requirement_id, skill_id)"
                            + " select ?, id from skills where name = ?",
                    id,
                    skill);
        }
        return id;
    }

    /** 이 회원의 점수 줄. "총점|추천|알림 시각", 비어 있으면 '-'. */
    public List<String> scores(long userId, long postingId) {
        return jdbc.queryForList(
                "select concat_ws('|', ifnull(total_score, '-'), is_recommended, ifnull(notified_at, '-'))"
                        + " from recommendation_scores where user_id = ? and posting_id = ?",
                String.class,
                userId,
                postingId);
    }

    /** "요건 id|맞음|찾은 문서" */
    public List<String> matches(long userId, long postingId) {
        return jdbc.queryForList(
                "select concat_ws('|', requirement_id, matched, ifnull(found_in_doc_type, '-'))"
                        + " from recommendation_matches where user_id = ? and posting_id = ? order by requirement_id",
                String.class,
                userId,
                postingId);
    }

    public void cleanUp() {
        postingIds.forEach(id -> jdbc.update("delete from job_postings where id = ?", id));
        companyIds.stream().distinct().forEach(id -> jdbc.update("delete from companies where id = ?", id));
        userIds.forEach(id -> {
            jdbc.update("delete from documents where user_id = ?", id);
            jdbc.update("delete from users where id = ?", id);
        });
    }

    private long insert(String sql, Object... args) {
        return jdbc.execute((java.sql.Connection connection) -> {
            try (var statement = connection.prepareStatement(sql, java.sql.Statement.RETURN_GENERATED_KEYS)) {
                for (int i = 0; i < args.length; i++) {
                    statement.setObject(i + 1, args[i]);
                }
                statement.executeUpdate();
                try (var keys = statement.getGeneratedKeys()) {
                    keys.next();
                    return keys.getLong(1);
                }
            }
        });
    }
}
