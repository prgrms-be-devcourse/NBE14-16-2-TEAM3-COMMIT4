package com.back.domain.document.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.back.domain.document.support.DocumentFixture;
import com.back.global.security.LoginUser;
import com.back.support.IntegrationTest;
import com.jayway.jsonpath.JsonPath;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** 검토 결과 직접 쓰기, 보기, 고치기 (명세 3-12, 3-13, 3-14). AI 가 만든 결과는 SQL 로 넣는다. AI 검토는 DocumentAiReviewTest 가 본다. */
@IntegrationTest
@AutoConfigureMockMvc
class DocumentReviewControllerTest {

    private static final List<String> ITEM_TABLES = List.of("job_categories", "regions", "skills", "talent_tags");

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbc;

    private DocumentFixture fixture;
    private Long userId;
    private Long documentId;
    private Long versionId;
    private Long java;
    private Long spring;
    private Long toeic;
    private Long seoul;
    private Long remote;
    private Long teamwork;
    private Long growth;

    @BeforeEach
    void setUp(@Value("${app.storage.path}") String folder) throws Exception {
        fixture = new DocumentFixture(jdbc, folder);
        userId = fixture.createUser();
        documentId = fixture.addDocument(userId, "RESUME", "이력서");
        versionId = fixture.addVersion(documentId, 1, null, "본문");
        java = idOf("skills", "Java");
        spring = idOf("skills", "Spring");
        toeic = idOf("skills", "TOEIC");
        seoul = idOf("regions", "서울");
        remote = idOf("regions", "원격");
        teamwork = idOf("talent_tags", "협업");
        growth = idOf("talent_tags", "성장");
    }

    @AfterEach
    void tearDown() throws Exception {
        fixture.clean();
    }

    // ---------- 직접 쓰기와 보기 ----------

    @Test
    @DisplayName("직접 쓰면 201 로 명세 3-13 의 모든 칸을 주고, 모든 항목은 USER 다. 다시 봐도 같다")
    void write() throws Exception {
        String response = body(write(
                        userId,
                        versionId,
                        manual(items(
                                "[\"DATA\", \"BACKEND\", \"DATA\"]",
                                "2",
                                "\"BACHELOR\"",
                                List.of(remote, seoul, seoul),
                                "{\"id\": %d, \"score\": 900}, {\"id\": %d}".formatted(toeic, java),
                                List.of(growth),
                                "\"결제 API 개발\", \"해커톤 1등\"")))
                .andExpect(status().isCreated()));

        List<Integer> experienceIds = JsonPath.read(response, "$.data.experiences[*].id");
        String expected = """
                {"success": true, "data": {
                  "id": %d, "documentVersionId": %d, "docType": "RESUME", "method": "MANUAL", "status": "DONE",
                  "normalizedAt": "%s",
                  "jobCategories": [{"value": "BACKEND", "origin": "USER"}, {"value": "DATA", "origin": "USER"}],
                  "careerYears": 2, "education": "BACHELOR",
                  "regions": [%s],
                  "skills": [%s],
                  "talentTags": [{"id": %d, "name": "성장", "origin": "USER"}],
                  "experiences": [{"id": %d, "content": "결제 API 개발", "origin": "USER"},
                                  {"id": %d, "content": "해커톤 1등", "origin": "USER"}],
                  "isBase": false, "aiResultVersion": null
                }}
                """.formatted(
                        reviewIdOf(versionId),
                        versionId,
                        JsonPath.<String>read(response, "$.data.normalizedAt"),
                        inIdOrder(
                                seoul,
                                "{\"id\": %d, \"name\": \"서울\", \"origin\": \"USER\"}".formatted(seoul),
                                remote,
                                "{\"id\": %d, \"name\": \"원격\", \"origin\": \"USER\"}".formatted(remote)),
                        inIdOrder(
                                java,
                                "{\"id\": %d, \"name\": \"Java\", \"score\": null, \"maxScore\": null, \"origin\": \"USER\"}"
                                        .formatted(java),
                                toeic,
                                "{\"id\": %d, \"name\": \"TOEIC\", \"score\": 900, \"maxScore\": 990, \"origin\": \"USER\"}"
                                        .formatted(toeic)),
                        growth,
                        experienceIds.get(0),
                        experienceIds.get(1));
        assertThat(JsonPath.<String>read(response, "$.data.normalizedAt")).endsWith("+09:00");
        load(userId, versionId).andExpect(status().isOk()).andExpect(content().json(expected, JsonCompareMode.STRICT));
        assertThat(body(load(userId, versionId))).isEqualTo(response);
    }

    @Test
    @DisplayName("쓸 것이 없는 칸은 null 과 빈 목록으로 저장된다. 글자를 뽑지 못한 버전도 된다")
    void writeEmpty() throws Exception {
        Long failed = fixture.addVersion(documentId, 2, null, null);

        write(userId, failed, manual(empty())).andExpect(status().isCreated());

        load(userId, failed)
                .andExpect(jsonPath("$.data.careerYears").value((Object) null))
                .andExpect(jsonPath("$.data.education").value((Object) null))
                .andExpect(jsonPath("$.data.jobCategories").isEmpty())
                .andExpect(jsonPath("$.data.regions").isEmpty())
                .andExpect(jsonPath("$.data.skills").isEmpty())
                .andExpect(jsonPath("$.data.talentTags").isEmpty())
                .andExpect(jsonPath("$.data.experiences").isEmpty());
    }

    @Test
    @DisplayName("방법이 없거나 목록에 없는 방법이면 400 이고 아무것도 저장하지 않는다")
    void wrongMethod() throws Exception {
        expectError(write(userId, versionId, "{%s}".formatted(empty())), 400, "VALIDATION_FAILED")
                .andExpect(jsonPath("$.error.fieldErrors[0].field").value("method"));
        expectError(write(userId, versionId, "{}"), 400, "VALIDATION_FAILED");
        expectError(
                write(userId, versionId, "{\"method\": \"ROBOT\", %s}".formatted(empty())), 400, "VALIDATION_FAILED");

        expectError(load(userId, versionId), 404, "REVIEW_NOT_FOUND");
    }

    @Test
    @DisplayName("기타 문서는 400, 결과가 이미 있으면 409 와 그 결과의 id 를 준다")
    void cannotWrite() throws Exception {
        Long etc = fixture.addVersion(fixture.addDocument(userId, "ETC", "기타"), 1, null, "본문");
        expectError(write(userId, etc, manual(empty())), 400, "DOC_TYPE_NOT_REVIEWABLE");

        for (String method : List.of("AI", "MANUAL")) {
            Long reviewed = fixture.addVersion(fixture.addDocument(userId, "RESUME", method), 1, null, "본문");
            Long reviewId = fixture.addReview(reviewed, method);
            expectError(write(userId, reviewed, manual(empty())), 409, "REVIEW_ALREADY_EXISTS")
                    .andExpect(jsonPath("$.error.details.reviewId").value(reviewId));
        }
    }

    @Test
    @DisplayName("로그인하지 않으면 401, 없거나 남의 버전과 검토는 404 다")
    void notMine() throws Exception {
        Long other = fixture.createUser();
        Long reviewId = fixture.addReview(versionId, "AI");
        String update = "{%s}".formatted(empty());

        for (MockHttpServletRequestBuilder request : List.of(
                post("/api/v1/document-versions/{id}/reviews", versionId).content(manual(empty())),
                get("/api/v1/document-versions/{id}/review", versionId),
                put("/api/v1/document-reviews/{id}", reviewId).content(update))) {
            mockMvc.perform(request.contentType(MediaType.APPLICATION_JSON)).andExpect(status().isUnauthorized());
        }
        expectError(write(other, versionId, manual(empty())), 404, "NOT_FOUND");
        expectError(load(other, versionId), 404, "NOT_FOUND");
        expectError(update(other, reviewId, update), 404, "NOT_FOUND");
        expectError(load(userId, Long.MAX_VALUE), 404, "NOT_FOUND");
        expectError(update(userId, Long.MAX_VALUE, update), 404, "NOT_FOUND");
    }

    @Test
    @DisplayName("같은 버전에 동시에 직접 써도 하나만 201 이고 나머지는 500 이 아니라 409 다")
    void writeTogether() throws Exception {
        String request = manual(empty());

        List<Integer> statuses = together(Collections.nCopies(
                8,
                () -> write(userId, versionId, request)
                        .andReturn()
                        .getResponse()
                        .getStatus()));

        assertThat(statuses).containsOnlyOnce(201).hasSize(8);
        assertThat(statuses.stream().filter(code -> code == 409)).hasSize(7);
    }

    // ---------- 고치기 ----------

    @Test
    @DisplayName("그대로 둔 항목은 AI, 더하거나 바꾼 항목은 USER 가 된다. 점수만 바꿔도 USER 이고 빠진 항목은 지워진다")
    void updateOrigins() throws Exception {
        Long reviewId = addAiReview(versionId);
        Long kept = addAiExperience(reviewId, "그대로");
        Long changed = addAiExperience(reviewId, "옛 내용");
        Long removed = addAiExperience(reviewId, "지울 것");

        String response = body(update(
                        userId,
                        reviewId,
                        "{%s}"
                                .formatted(items(
                                        "[\"BACKEND\", \"DATA\"]",
                                        "3",
                                        "\"MASTER\"",
                                        List.of(seoul, remote),
                                        "{\"id\": %d}, {\"id\": %d, \"score\": 905}, {\"id\": %d}"
                                                .formatted(java, toeic, spring),
                                        List.of(teamwork, growth),
                                        """
                                {"id": %d, "content": "그대로"}, {"id": null, "content": "새 경험"},
                                {"id": %d, "content": "새 내용"}""".formatted(kept, changed))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.method").value("AI"))
                .andExpect(jsonPath("$.data.careerYears").value(3))
                .andExpect(jsonPath("$.data.education").value("MASTER"))
                .andExpect(jsonPath("$.data.normalizedAt").value("2026-12-20T21:01:00+09:00")));

        assertThat(JsonPath.<List<String>>read(response, "$.data.jobCategories[*].origin"))
                .containsExactly("AI", "USER");
        assertThat(originOf(response, "regions", seoul)).isEqualTo("AI");
        assertThat(originOf(response, "regions", remote)).isEqualTo("USER");
        assertThat(originOf(response, "skills", java)).isEqualTo("AI");
        assertThat(originOf(response, "skills", toeic)).isEqualTo("USER");
        assertThat(originOf(response, "skills", spring)).isEqualTo("USER");
        assertThat(originOf(response, "talentTags", teamwork)).isEqualTo("AI");
        assertThat(originOf(response, "talentTags", growth)).isEqualTo("USER");
        assertThat(JsonPath.<List<String>>read(response, "$.data.experiences[*].content"))
                .containsExactly("그대로", "새 내용", "새 경험");
        assertThat(JsonPath.<List<String>>read(response, "$.data.experiences[*].origin"))
                .containsExactly("AI", "USER", "USER");
        assertThat(JsonPath.<List<Integer>>read(response, "$.data.experiences[*].id"))
                .doesNotContain(removed.intValue())
                .doesNotContainNull();
        assertThat(body(load(userId, versionId))).isEqualTo(response);
    }

    @Test
    @DisplayName("받은 결과를 그대로 다시 보내면 아무 origin 도 바뀌지 않고, 모두 비우면 모두 지워진다")
    void updateSameThenEmpty() throws Exception {
        Long reviewId = addAiReview(versionId);
        Long experience = addAiExperience(reviewId, "경험");
        String before = body(load(userId, versionId));

        String same = "{%s}"
                .formatted(items(
                        "[\"BACKEND\"]",
                        "2",
                        "\"BACHELOR\"",
                        List.of(seoul),
                        "{\"id\": %d, \"score\": null}, {\"id\": %d, \"score\": 900}".formatted(java, toeic),
                        List.of(teamwork),
                        "{\"id\": %d, \"content\": \"경험\"}".formatted(experience)));
        assertThat(body(update(userId, reviewId, same).andExpect(status().isOk())))
                .isEqualTo(before);

        update(userId, reviewId, "{%s}".formatted(empty())).andExpect(status().isOk());
        assertThat(countItems(reviewId)).isZero();
    }

    @Test
    @DisplayName("잘못된 값은 쓰기와 고치기 모두 400 이고 저장된 결과는 그대로다")
    void badRequest() throws Exception {
        Long reviewId = addAiReview(versionId);
        Long mine = addAiExperience(reviewId, "경험");
        Long otherVersion = fixture.addVersion(documentId, 2, null, "본문");
        Long others = addAiExperience(addAiReview(otherVersion), "다른 결과의 경험");
        Long newVersion = fixture.addVersion(documentId, 3, null, "본문");
        String before = body(load(userId, versionId));

        List<List<String>> cases = List.of(
                List.of("VALIDATION_FAILED", withSkills("{\"id\": %d, \"score\": 991}".formatted(toeic))),
                List.of("VALIDATION_FAILED", withSkills("{\"id\": %d, \"score\": -1}".formatted(toeic))),
                List.of("VALIDATION_FAILED", withSkills("{\"id\": %d, \"score\": 900.5}".formatted(toeic))),
                List.of("VALIDATION_FAILED", withSkills("{\"id\": %d, \"score\": 1}".formatted(java))),
                List.of("VALIDATION_FAILED", withSkills("{\"id\": %d}, {\"id\": %d}".formatted(java, java))),
                List.of("UNKNOWN_SKILL", withSkills("{\"id\": 999999999}")),
                List.of("UNKNOWN_REGION", items("[]", "null", "null", List.of(999999999L), "", List.of(), "")),
                List.of("VALIDATION_FAILED", items("[]", "null", "null", List.of(), "", List.of(999999999L), "")),
                List.of("VALIDATION_FAILED", items("[\"CHEF\"]", "null", "null", List.of(), "", List.of(), "")),
                List.of("VALIDATION_FAILED", items("[]", "61", "null", List.of(), "", List.of(), "")),
                List.of("VALIDATION_FAILED", items("[]", "1.5", "null", List.of(), "", List.of(), "")),
                List.of("VALIDATION_FAILED", empty().replace("\"skills\"", "\"skillIds\"")));
        for (List<String> each : cases) {
            expectError(write(userId, newVersion, manual(each.get(1))), 400, each.get(0));
            expectError(update(userId, reviewId, "{%s}".formatted(each.get(1))), 400, each.get(0));
        }
        expectError(write(userId, newVersion, manual(withExperiences("\" \""))), 400, "VALIDATION_FAILED");
        for (String experiences : List.of(
                "{\"id\": null, \"content\": \" \"}",
                "{\"id\": %d, \"content\": \"남의 것\"}".formatted(others),
                "{\"id\": %d, \"content\": \"1\"}, {\"id\": %d, \"content\": \"2\"}".formatted(mine, mine))) {
            expectError(
                    update(userId, reviewId, "{%s}".formatted(withExperiences(experiences))), 400, "VALIDATION_FAILED");
        }

        assertThat(body(load(userId, versionId))).isEqualTo(before);
        expectError(load(userId, newVersion), 404, "REVIEW_NOT_FOUND");
    }

    @Test
    @DisplayName("경험은 한글 2만 자까지 저장되고, 넘으면 500 이 아니라 400 이다")
    void longExperience() throws Exception {
        String longest = "가".repeat(20_000);

        expectError(
                write(userId, versionId, manual(withExperiences("\"" + longest + "가\""))), 400, "VALIDATION_FAILED");
        write(userId, versionId, manual(withExperiences("\"" + longest + "\""))).andExpect(status().isCreated());

        load(userId, versionId)
                .andExpect(jsonPath("$.data.experiences[0].content").value(longest));
    }

    @Test
    @DisplayName("경험은 쓰기와 고치기 모두 100개까지 되고, 101개는 400 이다")
    void tooManyExperiences() throws Exception {
        String written = String.join(",", Collections.nCopies(100, "\"경험\""));
        String updated = String.join(",", Collections.nCopies(100, "{\"id\": null, \"content\": \"고친 경험\"}"));

        expectError(write(userId, versionId, manual(withExperiences(written + ",\"경험\""))), 400, "VALIDATION_FAILED");
        write(userId, versionId, manual(withExperiences(written)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.experiences.length()").value(100));

        Long reviewId = reviewIdOf(versionId);
        expectError(
                update(
                        userId,
                        reviewId,
                        "{%s}".formatted(withExperiences(updated + ",{\"id\": null, \"content\": \"경험\"}"))),
                400,
                "VALIDATION_FAILED");
        update(userId, reviewId, "{%s}".formatted(withExperiences(updated)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.experiences.length()").value(100));
    }

    // 가운데 id 의 스킬 하나와, 그 앞뒤 id 를 더한 셋을 번갈아 보낸다. 앞뒤 양쪽에 새 줄이 들어가야 옆 결과와 서로 기다리게 되어,
    // READ_COMMITTED 를 빼면 교착 상태가 난다.
    @Test
    @DisplayName("서로 다른 회원들이 동시에 고쳐도 모두 성공한다")
    void otherUsersUpdateTogether() throws Exception {
        List<Long> users = new ArrayList<>();
        List<Long> reviews = new ArrayList<>();
        for (int i = 0; i < 8; i++) {
            Long user = fixture.createUser();
            users.add(user);
            reviews.add(addAiReview(fixture.addVersion(fixture.addDocument(user, "RESUME", "이력서"), 1, null, "본문")));
        }

        assertThat(spring).isBetween(java + 1, toeic - 1);

        List<Integer> statuses = new ArrayList<>();
        for (int round = 0; round < 30; round++) {
            String skills = round % 2 == 0
                    ? "{\"id\": %d}".formatted(spring)
                    : "{\"id\": %d}, {\"id\": %d, \"score\": %d}, {\"id\": %d}".formatted(java, toeic, round, spring);
            String request = "{%s}".formatted(withSkills(skills));
            List<Callable<Integer>> calls = new ArrayList<>();
            for (int i = 0; i < users.size(); i++) {
                Long user = users.get(i);
                Long review = reviews.get(i);
                calls.add(() ->
                        update(user, review, request).andReturn().getResponse().getStatus());
            }
            statuses.addAll(together(calls));
        }

        assertThat(statuses).hasSize(240).containsOnly(200);
    }

    // ---------- 다른 기능과 함께 ----------

    @Test
    @DisplayName("직접 쓴 버전을 베이스로 정하면 결과와 문서 상세에 보인다. 검토하지 않은 버전의 review 는 null 이다")
    void baseAndDetail() throws Exception {
        Long v2 = fixture.addVersion(documentId, 2, null, "본문");
        write(userId, versionId, manual(empty())).andExpect(status().isCreated());

        perform(
                        userId,
                        put("/api/v1/base-documents/RESUME")
                                .content("{\"documentVersionId\": %d}".formatted(versionId)))
                .andExpect(status().isOk());

        load(userId, versionId).andExpect(jsonPath("$.data.isBase").value(true));
        perform(userId, get("/api/v1/documents/{id}", documentId))
                .andExpect(jsonPath("$.data.versions[0].id").value(v2))
                .andExpect(jsonPath("$.data.versions[0].review").value((Object) null))
                .andExpect(jsonPath("$.data.versions[1].review.id")
                        .value(reviewIdOf(versionId).intValue()))
                .andExpect(jsonPath("$.data.versions[1].review.method").value("MANUAL"))
                .andExpect(jsonPath("$.data.versions[1].review.status").value("DONE"));
    }

    @Test
    @DisplayName("검토 결과가 있어도 버전과 문서가 지워지고, 결과의 항목도 모두 사라진다")
    void deleteReviewed() throws Exception {
        Long v2 = fixture.addVersion(documentId, 2, null, "본문");
        Long v3 = fixture.addVersion(documentId, 3, null, "본문");
        List<Long> reviewIds = List.of(addAiReview(versionId), addAiReview(v2), addAiReview(v3));
        reviewIds.forEach(id -> addAiExperience(id, "경험"));
        fixture.setBase(userId, "RESUME", v3);

        perform(userId, delete("/api/v1/documents/{id}/versions/{versionId}", documentId, versionId))
                .andExpect(status().isNoContent());
        assertThat(countItems(reviewIds.get(0))).isZero();
        assertThat(countItems(reviewIds.get(1))).isEqualTo(6);

        perform(userId, delete("/api/v1/documents/{id}", documentId)).andExpect(status().isOk());
        for (Long reviewId : reviewIds) {
            assertThat(countItems(reviewId)).isZero();
            assertThat(jdbc.queryForObject(
                            "select count(*) from normalized_documents where id = ?", Integer.class, reviewId))
                    .isZero();
        }
    }

    // ---------- 도우미 ----------

    /** AI 가 만든 것처럼 직무, 지역, 꼬리표 하나씩과 스킬 둘을 넣는다. */
    private Long addAiReview(Long version) {
        Long reviewId = fixture.addReview(version, "AI");
        jdbc.update(
                "update normalized_documents set career_years = 2, education = 'BACHELOR',"
                        + " created_at = '2026-12-20 21:01:00' where id = ?",
                reviewId);
        jdbc.update("insert into normalized_document_job_categories values (?, 'BACKEND', 'AI')", reviewId);
        jdbc.update("insert into normalized_document_regions values (?, ?, 'AI')", reviewId, seoul);
        jdbc.update("insert into normalized_document_talent_tags values (?, ?, 'AI')", reviewId, teamwork);
        String skill =
                "insert into normalized_document_skills (normalized_document_id, skill_id, score, origin) values (?, ?, ?, 'AI')";
        jdbc.update(skill, reviewId, java, null);
        jdbc.update(skill, reviewId, toeic, 900);
        return reviewId;
    }

    private Long addAiExperience(Long reviewId, String text) {
        jdbc.update(
                "insert into normalized_document_experiences (normalized_document_id, content, origin) values (?, ?, 'AI')",
                reviewId,
                text);
        return jdbc.queryForObject(
                "select max(id) from normalized_document_experiences where normalized_document_id = ?",
                Long.class,
                reviewId);
    }

    /** 이 결과에 달린 모든 항목의 수. */
    private int countItems(Long reviewId) {
        int count = 0;
        List<String> tables = new ArrayList<>(ITEM_TABLES);
        tables.add("experiences");
        for (String table : tables) {
            count += jdbc.queryForObject(
                    "select count(*) from normalized_document_" + table + " where normalized_document_id = ?",
                    Integer.class,
                    reviewId);
        }
        return count;
    }

    private Long reviewIdOf(Long version) {
        return jdbc.queryForObject(
                "select id from normalized_documents where document_version_id = ?", Long.class, version);
    }

    private Long idOf(String table, String name) {
        return jdbc.queryForObject("select id from " + table + " where name = ?", Long.class, name);
    }

    private static String items(
            String jobCategories,
            String careerYears,
            String education,
            List<Long> regionIds,
            String skills,
            List<Long> talentTagIds,
            String experiences) {
        return """
                "jobCategories": %s, "careerYears": %s, "education": %s, "regionIds": %s,
                "skills": [%s], "talentTagIds": %s, "experiences": [%s]
                """.formatted(jobCategories, careerYears, education, regionIds, skills, talentTagIds, experiences);
    }

    private static String empty() {
        return withSkills("");
    }

    private static String withSkills(String skills) {
        return items("[]", "null", "null", List.of(), skills, List.of(), "");
    }

    private static String withExperiences(String experiences) {
        return items("[]", "null", "null", List.of(), "", List.of(), experiences);
    }

    private static String manual(String items) {
        return "{\"method\": \"MANUAL\", %s}".formatted(items);
    }

    private static String inIdOrder(Long firstId, String first, Long secondId, String second) {
        return firstId < secondId ? first + ", " + second : second + ", " + first;
    }

    private static String originOf(String response, String list, Long id) {
        return JsonPath.<List<String>>read(response, "$.data.%s[?(@.id == %d)].origin".formatted(list, id))
                .getFirst();
    }

    private ResultActions write(Long user, Long version, String request) throws Exception {
        return perform(
                user, post("/api/v1/document-versions/{id}/reviews", version).content(request));
    }

    private ResultActions load(Long user, Long version) throws Exception {
        return perform(user, get("/api/v1/document-versions/{id}/review", version));
    }

    private ResultActions update(Long user, Long reviewId, String request) throws Exception {
        return perform(user, put("/api/v1/document-reviews/{id}", reviewId).content(request));
    }

    private ResultActions perform(Long user, MockHttpServletRequestBuilder request) throws Exception {
        return mockMvc.perform(request.contentType(MediaType.APPLICATION_JSON)
                .with(authentication(
                        UsernamePasswordAuthenticationToken.authenticated(new LoginUser(user), null, List.of()))));
    }

    private static String body(ResultActions result) throws Exception {
        return result.andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
    }

    private static ResultActions expectError(ResultActions result, int status, String code) throws Exception {
        return result.andExpect(status().is(status))
                .andExpect(jsonPath("$.error.code").value(code));
    }

    /** 모두 한꺼번에 시작하고 결과를 모은다. */
    private static List<Integer> together(List<Callable<Integer>> calls) throws Exception {
        CountDownLatch start = new CountDownLatch(1);
        List<Integer> results = new ArrayList<>();
        try (ExecutorService executor = Executors.newFixedThreadPool(calls.size())) {
            List<Future<Integer>> futures = new ArrayList<>();
            for (Callable<Integer> call : calls) {
                futures.add(executor.submit(() -> {
                    start.await();
                    return call.call();
                }));
            }
            start.countDown();
            for (Future<Integer> future : futures) {
                results.add(future.get());
            }
        }
        return results;
    }
}
