package com.back.domain.recommendation.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.back.global.security.LoginUser;
import com.back.support.IntegrationTest;
import com.back.support.RecommendationFixture;
import com.jayway.jsonpath.DocumentContext;
import com.jayway.jsonpath.JsonPath;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.web.servlet.MockMvc;

/** 저장한 점수가 공고와 홈 응답에 보이는지 확인한다. */
@IntegrationTest
@AutoConfigureMockMvc
class RecommendationShownTest {

    @Autowired
    private RecommendationService service;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbc;

    private RecommendationFixture fixture;
    private long userId;

    @BeforeEach
    void setUp() {
        fixture = new RecommendationFixture(jdbc);
        userId = fixture.user();
        fixture.profile(userId, 3, "Java");
        jdbc.update("insert into career_profile_job_categories (user_id, job_category) values (?, 'BACKEND')", userId);
        fixture.base(userId, "RESUME");
    }

    @AfterEach
    void cleanUp() {
        fixture.cleanUp();
    }

    /** 필수 요건 다섯 줄 가운데 matched 줄이 맞는 공고. */
    private long posting(int matched) {
        long posting = fixture.posting();
        for (int i = 0; i < 5; i++) {
            fixture.requirement(posting, "REQUIRED", i < matched ? "Java" : "AWS");
        }
        fixture.requirement(posting, "PREFERRED", "Java");
        return posting;
    }

    private DocumentContext call(String url) throws Exception {
        return JsonPath.parse(mockMvc.perform(get(url).with(authentication(
                        new UsernamePasswordAuthenticationToken(new LoginUser(userId), null, List.of()))))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString(StandardCharsets.UTF_8));
    }

    private Object shown(long postingId) throws Exception {
        return call("/api/v1/postings/" + postingId).read("$.data.recommendation");
    }

    @Test
    @DisplayName("점수가 있으면 80점 이상은 HIGH, 60점 이상은 MEDIUM, 그 아래는 LOW 로 준다")
    void fitLevel() throws Exception {
        long high = posting(5); // 100
        long medium = posting(3); // (36 + 25) / 85 = 71.76
        long low = posting(2); // (24 + 25) / 85 = 57.65
        service.calculateForUser(userId);

        assertThat(shown(high)).isEqualTo(Map.of("isRecommended", true, "fitLevel", "HIGH"));
        assertThat(shown(medium)).isEqualTo(Map.of("isRecommended", true, "fitLevel", "MEDIUM"));
        assertThat(shown(low)).isEqualTo(Map.of("isRecommended", false, "fitLevel", "LOW"));
    }

    @Test
    @DisplayName("줄이 없거나 점수가 비어 있으면 null 이다")
    void noScore() throws Exception {
        long posting = posting(5);
        assertThat(shown(posting)).isNull();

        service.calculate(userId, posting);
        jdbc.update("delete from base_documents where user_id = ?", userId);
        service.calculate(userId, posting);

        assertThat(shown(posting)).isNull();
    }

    @Test
    @DisplayName("홈의 추천 공고에도 맞는 정도가 채워진다")
    void home() throws Exception {
        posting(5);
        service.calculateForUser(userId);

        DocumentContext home = call("/api/v1/home");

        assertThat(home.<List<String>>read("$.data.recommendations.items[*].recommendation.fitLevel"))
                .contains("HIGH");
    }

    @Test
    @DisplayName("점수가 없는 공고도 공고 목록에 그대로 나온다")
    void listKeepsUnscoredPosting() throws Exception {
        String title = "목록확인" + userId;
        long scored = posting(5);
        long unscored = fixture.posting();
        fixture.requirement(unscored, "REQUIRED", "Java");
        jdbc.update("update job_postings set title = ? where id in (?, ?)", title, scored, unscored);
        service.calculateForUser(userId);

        DocumentContext list = call("/api/v1/postings?query=" + title);

        assertThat(list.<List<Integer>>read("$.data.items[*].id"))
                .containsExactlyInAnyOrder((int) scored, (int) unscored);
        assertThat(list.<List<Object>>read("$.data.items[?(@.id == " + unscored + ")].recommendation"))
                .containsOnlyNulls();
        assertThat(list.<List<String>>read("$.data.items[?(@.id == " + scored + ")].recommendation.fitLevel"))
                .containsExactly("HIGH");
    }
}
