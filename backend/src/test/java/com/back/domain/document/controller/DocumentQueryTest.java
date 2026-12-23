package com.back.domain.document.controller;

import static com.back.domain.document.support.DocumentFixture.MB;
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
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** 문서 용량 조회. */
@IntegrationTest
@AutoConfigureMockMvc
class DocumentQueryTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbc;

    private DocumentFixture fixture;
    private Long userId;

    @BeforeEach
    void setUp(@Value("${app.storage.path}") String folder) throws Exception {
        fixture = new DocumentFixture(jdbc, folder);
        userId = fixture.createUser();
    }

    @AfterEach
    void tearDown() throws Exception {
        fixture.clean();
    }

    // ---------- 공통 ----------

    @ParameterizedTest
    @ValueSource(strings = {"/api/v1/documents/storage"})
    @DisplayName("토큰이 없으면 401")
    void loginRequired(String path) throws Exception {
        mockMvc.perform(get(path))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.code").value("LOGIN_REQUIRED"));
    }

    // ---------- 용량 ----------

    @Test
    @DisplayName("용량은 내 파일 크기의 합이고, 파일이 없으면 0 이다. 남의 파일은 세지 않는다")
    void storage() throws Exception {
        fixture.useStorage(fixture.createUser(), 5 * MB);
        call("/storage").andExpect(status().isOk()).andExpect(content().json("""
                        {"success": true, "data": {"usedBytes": 0, "limitBytes": 209715200}}
                        """));

        fixture.useStorage(userId, 40 * MB); // 30MB + 10MB 두 파일
        call("/storage").andExpect(jsonPath("$.data.usedBytes").value(40 * MB));
    }

    // ---------- 도우미 ----------

    /** /api/v1/documents 뒤에 path 를 붙여 부른다. */
    private ResultActions call(String path) throws Exception {
        return perform(get("/api/v1/documents" + path));
    }

    /** 토큰 검사를 건너뛰고 로그인한 것으로 한다. */
    private ResultActions perform(MockHttpServletRequestBuilder request) throws Exception {
        return mockMvc.perform(request.with(
                authentication(new UsernamePasswordAuthenticationToken(new LoginUser(userId), null, List.of()))));
    }
}
