package com.back.domain.application.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.back.domain.analysis.repository.TailoredAnalysisRepository;
import com.back.domain.application.service.ApplicationCreator;
import com.back.domain.application.service.ApplicationService;
import com.back.domain.posting.entity.JobPosting;
import com.back.global.exception.BusinessException;
import com.back.global.exception.ErrorCode;
import com.back.global.security.LoginUser;
import com.back.support.IntegrationTest;
import com.back.support.PostingFixture;
import com.jayway.jsonpath.JsonPath;
import jakarta.persistence.EntityManager;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.support.TransactionTemplate;

@IntegrationTest
@AutoConfigureMockMvc
class ApplicationSaveCommitTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ApplicationService applicationService;

    @Autowired
    private ApplicationCreator applicationCreator;

    @MockitoSpyBean
    private TailoredAnalysisRepository analysisRepository;

    @Autowired
    private TransactionTemplate transactionTemplate;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private EntityManager em;

    private Long userId;
    private JobPosting posting;

    @BeforeEach
    void setUp() {
        userId = PostingFixture.insertUser(jdbc, UUID.randomUUID() + "@example.com");
        posting = transactionTemplate.execute(
                tx -> PostingFixture.posting(em, "https://example.com/jobs/" + UUID.randomUUID()));
    }

    @AfterEach
    void tearDown() {
        jdbc.update("delete from users where id = ?", userId);
        jdbc.update("delete from job_postings where id = ?", posting.getId());
        jdbc.update("delete from companies where id = ?", posting.getCompany().getId());
    }

    @Test
    @DisplayName("공고를 담으면 201 과 지원 요약을 주고, PREPARING 지원과 이력을 하나씩 넣는다")
    void save() throws Exception {
        String body = mockMvc.perform(post("/api/v1/applications")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"postingId\": %d}".formatted(posting.getId()))
                        .with(authentication(
                                new UsernamePasswordAuthenticationToken(new LoginUser(userId), null, List.of()))))
                .andExpect(status().isCreated())
                .andReturn()
                .getResponse()
                .getContentAsString(StandardCharsets.UTF_8);

        Map<String, Object> response = JsonPath.read(body, "$");
        Map<String, Object> data = JsonPath.read(body, "$.data");
        Long applicationId = jdbc.queryForObject("select id from applications where user_id = ?", Long.class, userId);
        assertThat(response).containsOnlyKeys("success", "data").containsEntry("success", true);
        assertThat(data)
                .containsOnlyKeys("id", "status", "posting", "documents", "deadlineAlertOn", "createdAt")
                .containsEntry("id", applicationId.intValue())
                .containsEntry("status", "PREPARING")
                .containsEntry("deadlineAlertOn", true);
        assertThat((String) data.get("createdAt")).matches("\\d{4}-\\d{2}-\\d{2}T[0-9:.]+\\+09:00");
        Map<String, Object> expectedPosting = new LinkedHashMap<>();
        expectedPosting.put("id", posting.getId().intValue());
        expectedPosting.put("companyName", "테스트회사");
        expectedPosting.put("logoUrl", null);
        expectedPosting.put("title", "회계 담당자");
        expectedPosting.put("deadline", null);
        expectedPosting.put("status", "OPEN");
        assertThat(data.get("posting")).isEqualTo(expectedPosting);
        Map<String, Object> expectedDocuments = new LinkedHashMap<>();
        expectedDocuments.put("RESUME", null);
        expectedDocuments.put("PORTFOLIO", null);
        expectedDocuments.put("COVER_LETTER", null);
        assertThat(data.get("documents")).isEqualTo(expectedDocuments);

        assertThat(jdbc.queryForList("select status from applications where user_id = ?", String.class, userId))
                .containsExactly("PREPARING");
        assertThat(historyStatuses()).containsExactly("PREPARING");
    }

    @Test
    @DisplayName("같은 사용자가 동시에 담아도 하나만 성공하고 나머지는 ALREADY_SAVED 다")
    void saveTogether() throws Exception {
        int count = 8;
        CountDownLatch start = new CountDownLatch(1);
        List<Object> results = new ArrayList<>();
        try (ExecutorService executor = Executors.newFixedThreadPool(count)) {
            List<Future<Object>> futures = new ArrayList<>();
            for (int i = 0; i < count; i++) {
                futures.add(executor.submit(() -> {
                    start.await();
                    return applicationService.save(userId, posting.getId());
                }));
            }
            start.countDown();
            for (Future<Object> future : futures) {
                try {
                    future.get();
                    results.add("SAVED");
                } catch (ExecutionException e) {
                    if (!(e.getCause() instanceof BusinessException businessException)) {
                        throw e;
                    }
                    results.add(businessException.getErrorCode());
                }
            }
        }

        List<Object> expected = new ArrayList<>(Collections.nCopies(count - 1, ErrorCode.ALREADY_SAVED));
        expected.add("SAVED");
        assertThat(results).containsExactlyInAnyOrderElementsOf(expected);
        assertThat(applications()).isEqualTo(1);
        assertThat(historyStatuses()).containsExactly("PREPARING");
    }

    @Test
    @DisplayName("이미 있던 지원도 트랜잭션 밖에서 공고와 회사를 읽을 수 있다")
    void existingApplicationHasPosting() {
        applicationCreator.create(userId, posting);

        ApplicationCreator.Result existing = applicationCreator.create(userId, posting);

        assertThat(existing.created()).isFalse();
        assertThat(existing.application().getPosting().getCompany().getName()).isEqualTo("테스트회사");
    }

    @Test
    @DisplayName("분석 연결이 실패하면 지원과 이력도 남지 않는다")
    void rollback() {
        doThrow(new IllegalStateException("연결 실패")).when(analysisRepository).linkApplication(any(), any(), any());

        assertThatThrownBy(() -> applicationService.save(userId, posting.getId()))
                .hasMessageContaining("연결 실패");

        assertThat(applications()).isZero();
        assertThat(historyStatuses()).isEmpty();
    }

    private int applications() {
        return jdbc.queryForObject("select count(*) from applications where user_id = ?", Integer.class, userId);
    }

    private List<String> historyStatuses() {
        return jdbc.queryForList(
                "select h.status from application_status_histories h join applications a on a.id = h.application_id"
                        + " where a.user_id = ?",
                String.class,
                userId);
    }
}
