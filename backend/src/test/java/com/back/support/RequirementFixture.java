package com.back.support;

import com.back.domain.posting.entity.Company;
import com.back.domain.posting.entity.JobPosting;
import com.back.domain.posting.entity.PostingContent;
import jakarta.persistence.EntityManager;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/** 요건 정리 테스트의 준비물. 정리는 트랜잭션 밖에서 돌아서 테스트가 넣은 것을 기억해 두었다가 직접 지운다. */
public class RequirementFixture {

    private final EntityManager em;
    private final TransactionTemplate tx;
    private final JdbcTemplate jdbc;
    private final List<Long> postingIds = new ArrayList<>();
    private final List<Long> companyIds = new ArrayList<>();
    private final List<Long> userIds = new ArrayList<>();

    public RequirementFixture(EntityManager em, TransactionTemplate tx, JdbcTemplate jdbc) {
        this.em = em;
        this.tx = tx;
        this.jdbc = jdbc;
    }

    public Long user() {
        String email = "requirement-" + UUID.randomUUID() + "@example.com";
        Long id = tx.execute(status -> PostingFixture.insertUser(jdbc, email));
        userIds.add(id);
        return id;
    }

    /** 가져온 공고. 본문이 저장된다. */
    public Long imported(Long userId, String url, String description) {
        return save(company -> JobPosting.importedBy(userId, company, url, content(description)), "시험회사");
    }

    /** 수집한 공고. 본문을 저장하지 않는다. */
    public Long crawled(String url) {
        return save(company -> JobPosting.crawled(company, url, content(null)), "시험회사");
    }

    private Long save(java.util.function.Function<Company, JobPosting> posting, String companyName) {
        return tx.execute(status -> {
            Company company = new Company(companyName, null, null);
            em.persist(company);
            companyIds.add(company.getId());
            JobPosting saved = posting.apply(company);
            em.persist(saved);
            postingIds.add(saved.getId());
            return saved.getId();
        });
    }

    private static PostingContent content(String description) {
        return new PostingContent("총무 담당자", null, null, null, null, null, null, description, null);
    }

    public String status(Long postingId) {
        return jdbc.queryForObject(
                "select requirement_status from job_postings where id = ?", String.class, postingId);
    }

    /** "종류|문장|스킬,스킬|판정|연차|학력|꼬리표" 한 줄씩. */
    public List<String> requirements(Long postingId) {
        return jdbc.queryForList(
                "select concat_ws('|', r.kind, r.content,"
                        + " ifnull((select group_concat(concat(s.name, ifnull(concat('=', rs.min_score), ''))"
                        + " order by s.name) from posting_requirement_skills rs join skills s on s.id = rs.skill_id"
                        + " where rs.requirement_id = r.id), '-'),"
                        + " ifnull(r.match_mode, '-'), ifnull(r.min_career_years, '-'),"
                        + " ifnull(r.min_education, '-'), ifnull(t.name, '-'))"
                        + " from posting_requirements r left join talent_tags t on t.id = r.talent_tag_id"
                        + " where r.posting_id = ? order by r.sort_order",
                String.class,
                postingId);
    }

    public String career(Long postingId) {
        return jdbc.queryForObject(
                "select concat(ifnull(min_career_years, '-'), '/', ifnull(max_career_years, '-'))"
                        + " from job_postings where id = ?",
                String.class,
                postingId);
    }

    /** 이 공고의 호출 기록 "결과:까닭" */
    public List<String> calls(Long postingId) {
        return jdbc.queryForList(
                "select concat(result, ':', ifnull(error_code, '-'), ':', ifnull(user_id, '-'), ':', counted)"
                        + " from ai_call_logs where posting_id = ? order by id",
                String.class,
                postingId);
    }

    public void cleanUp() {
        postingIds.forEach(id -> {
            jdbc.update("delete from ai_call_logs where posting_id = ?", id);
            jdbc.update("delete from job_postings where id = ?", id);
        });
        companyIds.forEach(id -> jdbc.update("delete from companies where id = ?", id));
        userIds.forEach(id -> jdbc.update("delete from users where id = ?", id));
    }
}
