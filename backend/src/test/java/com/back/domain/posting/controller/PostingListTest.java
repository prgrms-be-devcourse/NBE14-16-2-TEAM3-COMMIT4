package com.back.domain.posting.controller;

import static org.assertj.core.api.Assertions.assertThat;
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
import com.jayway.jsonpath.JsonPath;
import jakarta.persistence.EntityManager;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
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

    @Test
    @DisplayName("마감 빠른 순, 상시 채용은 뒤, 같으면 id 순으로 겹치거나 빠짐 없이 이어 받는다")
    void pages() throws Exception {
        LocalDate today = LocalDate.now(ZoneId.systemDefault());
        JobPosting open1 = crawled(null);
        JobPosting later = crawled(today.plusDays(5));
        JobPosting soon1 = crawled(today.plusDays(1));
        JobPosting open2 = crawled(null);
        JobPosting soon2 = crawled(today.plusDays(1));
        JobPosting soon3 = crawled(today.plusDays(1));
        JobPosting open3 = crawled(null);

        List<Integer> ids = new ArrayList<>();
        String cursor = null;
        do {
            MockHttpServletRequestBuilder request =
                    get(URL).param("query", COMPANY).param("size", "2");
            if (cursor != null) {
                request.param("cursor", cursor);
            }
            String body = mockMvc.perform(request)
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.totalCount").value(7))
                    .andReturn()
                    .getResponse()
                    .getContentAsString();
            ids.addAll(JsonPath.<List<Integer>>read(body, "$.data.items[*].id"));
            cursor = JsonPath.read(body, "$.data.nextCursor");
            assertThat(JsonPath.<Boolean>read(body, "$.data.hasNext")).isEqualTo(cursor != null);
        } while (cursor != null && ids.size() <= 7);

        assertThat(ids)
                .containsExactlyElementsOf(Stream.of(soon1, soon2, soon3, later, open1, open2, open3)
                        .map(posting -> posting.getId().intValue())
                        .toList());
    }

    @Test
    @DisplayName("잘못된 커서와 범위를 벗어난 size 는 400 이다")
    void invalidPaging() throws Exception {
        for (String cursor : List.of("abc", "2026-13-01_1", "2026-12-01_x", "_")) {
            mockMvc.perform(get(URL).param("cursor", cursor))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error.code").value("VALIDATION_FAILED"));
        }
        for (String size : List.of("0", "51")) {
            mockMvc.perform(get(URL).param("size", size)).andExpect(status().isBadRequest());
        }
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
