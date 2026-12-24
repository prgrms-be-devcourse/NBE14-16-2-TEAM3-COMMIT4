package com.back.domain.document.controller;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.back.domain.document.support.DocumentFixture;
import com.back.global.security.LoginUser;
import com.back.support.IntegrationTest;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** 베이스 문서 보기. 검토 결과를 만드는 API 가 아직 없어서(CM4-10) 결과 행은 SQL 로 넣는다. */
@IntegrationTest
@AutoConfigureMockMvc
class BaseDocumentControllerTest {

    private static final String NONE = """
            {"success": true, "data": {"RESUME": null, "PORTFOLIO": null, "COVER_LETTER": null}}
            """;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbc;

    private DocumentFixture fixture;
    private Long userId;
    private Long documentId;
    private Long v2;

    @BeforeEach
    void setUp(@Value("${app.storage.path}") String folder) throws Exception {
        fixture = new DocumentFixture(jdbc, folder);
        userId = fixture.createUser();
        documentId = fixture.addDocument(userId, "RESUME", "백엔드 이력서");
        fixture.addVersion(documentId, 1, null, "본문");
        v2 = fixture.addVersion(documentId, 2, null, "본문");
    }

    @AfterEach
    void tearDown() throws Exception {
        fixture.clean();
    }

    @Test
    @DisplayName("베이스가 없으면 세 종류 모두 null 이다. 기타는 나오지 않고 남의 베이스도 보이지 않는다")
    void none() throws Exception {
        Long other = fixture.createUser();
        Long others = fixture.addVersion(fixture.addDocument(other, "RESUME", "남의 이력서"), 1, null, null);
        fixture.addReview(others, "AI");
        fixture.setBase(other, "RESUME", others);

        getBases().andExpect(status().isOk()).andExpect(content().json(NONE, JsonCompareMode.STRICT));
    }

    @Test
    @DisplayName("베이스가 있으면 문서, 버전, 검토 결과를 준다")
    void existing() throws Exception {
        Long reviewId = fixture.addReview(v2, "AI");
        fixture.setBase(userId, "RESUME", v2);

        getBases()
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.RESUME.documentId").value(documentId))
                .andExpect(jsonPath("$.data.RESUME.versionId").value(v2))
                .andExpect(jsonPath("$.data.RESUME.review.id").value(reviewId))
                .andExpect(jsonPath("$.data.RESUME.review.status").value("DONE"))
                .andExpect(jsonPath("$.data.PORTFOLIO").isEmpty());
    }

    private ResultActions getBases() throws Exception {
        return call(get("/api/v1/base-documents"));
    }

    private ResultActions call(MockHttpServletRequestBuilder request) throws Exception {
        return mockMvc.perform(request.with(
                authentication(new UsernamePasswordAuthenticationToken(new LoginUser(userId), null, List.of()))));
    }
}
