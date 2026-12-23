package com.back.domain.posting.controller;

import static org.hamcrest.Matchers.contains;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.back.domain.posting.entity.Company;
import com.back.domain.posting.entity.JobPosting;
import com.back.domain.posting.entity.PostingContent;
import com.back.domain.reference.entity.CompanySize;
import com.back.support.IntegrationTest;
import com.back.support.PostingFixture;
import jakarta.persistence.EntityManager;
import java.time.LocalDate;
import java.time.ZoneId;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

/** 다른 데이터가 있어도 통과하도록, 모든 요청을 이 테스트의 회사 이름으로 좁힌다. */
@IntegrationTest
@AutoConfigureMockMvc
@Transactional
class PostingListTest {

    private static final String COMPANY = "목록시험상사";
    private static final String URL = "/api/v1/postings";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private EntityManager em;

    private Company company;
    private int sequence;

    @BeforeEach
    void setUp() {
        company = new Company(COMPANY, null, CompanySize.STARTUP);
        em.persist(company);
    }

    @Test
    @DisplayName("로그인하지 않으면 수집 공고만 보이고, 남이 가져온 공고는 목록과 totalCount 에 없다")
    void anonymousSeesOnlyCrawled() throws Exception {
        JobPosting crawled = crawled(LocalDate.now(ZoneId.systemDefault()).plusDays(1));
        imported(PostingFixture.insertUser(jdbc, "list-owner@example.com"));

        mockMvc.perform(get(URL).param("query", COMPANY))
                .andExpect(status().isOk())
                .andExpect(
                        jsonPath("$.data.items[*].id", contains(crawled.getId().intValue())))
                .andExpect(jsonPath("$.data.items[0].company.name").value(COMPANY))
                .andExpect(jsonPath("$.data.items[0].isNew").value(true))
                .andExpect(jsonPath("$.data.items[0].sourceRemoved").value(false))
                .andExpect(jsonPath("$.data.totalCount").value(1))
                .andExpect(jsonPath("$.data.hasNext").value(false));
    }

    private JobPosting crawled(LocalDate deadline) {
        JobPosting posting = JobPosting.crawled(company, url(), content(deadline));
        em.persist(posting);
        return posting;
    }

    private JobPosting imported(Long ownerUserId) {
        JobPosting posting = JobPosting.importedBy(ownerUserId, company, url(), content(null));
        em.persist(posting);
        return posting;
    }

    private String url() {
        return "https://example.com/jobs/list-" + sequence++;
    }

    private static PostingContent content(LocalDate deadline) {
        return new PostingContent("회계 담당자", null, "경력", null, null, deadline, null, null, null);
    }
}
