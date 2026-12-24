package com.back.domain.posting.controller;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.back.domain.posting.entity.Company;
import com.back.domain.posting.entity.JobPosting;
import com.back.domain.posting.entity.PostingContent;
import com.back.domain.reference.entity.CompanySize;
import com.back.support.IntegrationTest;
import jakarta.persistence.EntityManager;
import java.time.LocalDate;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.annotation.Transactional;

@IntegrationTest
@AutoConfigureMockMvc
@Transactional
class PostingDetailTest {

    private static final String URL = "/api/v1/postings/{postingId}";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private EntityManager em;

    private Company company;
    private int sequence;

    @BeforeEach
    void setUp() {
        company = persist(new Company("상세시험상사", null, CompanySize.STARTUP));
    }

    @Test
    @DisplayName("로그인하지 않아도 수집 공고의 상세를 본다")
    void anonymousSeesCrawled() throws Exception {
        JobPosting posting = crawled();

        detail(posting)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.id").value(posting.getId()))
                .andExpect(jsonPath("$.data.company.name").value("상세시험상사"))
                .andExpect(jsonPath("$.data.title").value("회계 담당자"))
                .andExpect(jsonPath("$.data.deadline").value("2030-01-31"))
                .andExpect(jsonPath("$.data.sourceUrl").value(posting.getSourceUrl()))
                .andExpect(jsonPath("$.data.description").value("결산을 맡아요"))
                .andExpect(jsonPath("$.data.requirementStatus").value("PENDING"))
                .andExpect(jsonPath("$.data.updatedAt").isString());
    }

    private ResultActions detail(JobPosting posting) throws Exception {
        return mockMvc.perform(get(URL, posting.getId()));
    }

    private JobPosting crawled() {
        return persist(JobPosting.crawled(company, url(), content()));
    }

    private <T> T persist(T entity) {
        em.persist(entity);
        return entity;
    }

    private String url() {
        return "https://example.com/jobs/detail-" + sequence++;
    }

    private static PostingContent content() {
        return new PostingContent("회계 담당자", null, "경력", null, null, LocalDate.of(2030, 1, 31), null, "결산을 맡아요", null);
    }
}
