package com.back.domain.analysis.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.back.domain.document.support.DocumentFixture;
import com.back.global.security.LoginUser;
import com.back.support.IntegrationTest;
import com.jayway.jsonpath.JsonPath;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

@IntegrationTest
@AutoConfigureMockMvc
class AnalysisOptionsTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbc;

    private DocumentFixture fixture;
    private Long userId;
    private Long postingId;

    @BeforeEach
    void setUp(@Value("${app.storage.path}") String folder) throws Exception {
        fixture = new DocumentFixture(jdbc, folder);
        userId = fixture.createUser();
        postingId = fixture.addPosting(null, "토스", "Server Developer");
    }

    @AfterEach
    void tearDown() throws Exception {
        fixture.clean();
    }

    @Test
    @DisplayName("문서가 하나도 없어도 오류 없이 빈 값이 온다")
    void noDocuments() throws Exception {
        String response = body(options()
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.postingId").value(postingId)));

        assertThat(JsonPath.<Map<String, Object>>read(response, "$.data.defaults"))
                .containsOnlyKeys("RESUME", "PORTFOLIO", "COVER_LETTER")
                .containsEntry("RESUME", null)
                .containsEntry("PORTFOLIO", null)
                .containsEntry("COVER_LETTER", null);
        assertThat(JsonPath.<Map<String, Object>>read(response, "$.data.choices"))
                .containsExactlyInAnyOrderEntriesOf(
                        Map.of("RESUME", List.of(), "PORTFOLIO", List.of(), "COVER_LETTER", List.of()));
    }

    private ResultActions options() throws Exception {
        return perform(get("/api/v1/analyses/options").param("postingId", postingId.toString()));
    }

    private ResultActions perform(MockHttpServletRequestBuilder request) throws Exception {
        LoginUser loginUser = new LoginUser(userId);
        return mockMvc.perform(
                request.with(authentication(new UsernamePasswordAuthenticationToken(loginUser, null, List.of()))));
    }

    private static String body(ResultActions result) throws Exception {
        return result.andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
    }
}
