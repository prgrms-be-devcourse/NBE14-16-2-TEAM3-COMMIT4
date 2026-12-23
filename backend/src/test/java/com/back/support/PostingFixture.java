package com.back.support;

import com.back.domain.posting.entity.Company;
import com.back.domain.posting.entity.JobPosting;
import com.back.domain.posting.entity.PostingContent;
import com.back.domain.posting.entity.PostingRequirement;
import com.back.domain.posting.entity.RequirementKind;
import com.back.domain.reference.entity.CompanySize;
import jakarta.persistence.EntityManager;
import org.springframework.jdbc.core.JdbcTemplate;

/** 공고가 필요한 테스트가 함께 쓰는 준비물. */
public final class PostingFixture {

    private PostingFixture() {}

    /** users 는 다른 담당의 테이블이라 엔티티 없이 SQL 로 한 줄 넣는다. */
    public static Long insertUser(JdbcTemplate jdbcTemplate, String email) {
        jdbcTemplate.update("insert into users (email, nickname) values (?, '공고테스트')", email);
        return jdbcTemplate.queryForObject("select last_insert_id()", Long.class);
    }

    public static Company company(EntityManager em) {
        Company company = new Company("테스트회사", null, CompanySize.STARTUP);
        em.persist(company);
        return company;
    }

    public static JobPosting posting(EntityManager em) {
        return posting(em, "https://example.com/jobs/1");
    }

    public static JobPosting posting(EntityManager em, String sourceUrl) {
        JobPosting posting = JobPosting.crawled(company(em), sourceUrl, content(3, null));
        em.persist(posting);
        return posting;
    }

    public static PostingRequirement requirement(EntityManager em, JobPosting posting) {
        PostingRequirement requirement =
                new PostingRequirement(posting, RequirementKind.REQUIRED, "재무제표 작성 경험", null, null, null, null, 0);
        em.persist(requirement);
        return requirement;
    }

    public static PostingContent content(Integer minCareerYears, Integer maxCareerYears) {
        return new PostingContent("회계 담당자", null, "경력", minCareerYears, maxCareerYears, null, null, null, null);
    }
}
