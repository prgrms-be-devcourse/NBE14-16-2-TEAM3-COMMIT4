package com.back.domain.posting.requirement;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.back.domain.ai.client.AiCallException;
import com.back.domain.ai.client.AiClient;
import com.back.domain.ai.client.AiFailure;
import com.back.domain.ai.client.AiReply;
import com.back.domain.ai.client.DisabledAiClient;
import com.back.domain.ai.entity.AiCallType;
import com.back.domain.posting.crawl.PostingBodyReader;
import com.back.domain.posting.repository.PostingRequirementRepository;
import com.back.domain.posting.requirement.RequirementOrganizer.Outcome;
import com.back.domain.reference.entity.JobCategory;
import com.back.support.IntegrationTest;
import com.back.support.RequirementFixture;
import com.back.support.RequirementOrganizers;
import com.back.support.ScriptedAiClient;
import jakarta.persistence.EntityManager;
import java.util.Arrays;
import java.util.Optional;
import java.util.stream.Collectors;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.invocation.InvocationOnMock;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.support.TransactionTemplate;

@IntegrationTest
@Import(RequirementOrganizers.class)
class RequirementOrganizerTest {

    private static final String URL = "https://example.com/jobs/organize";
    private static final String BODY = "총무를 뽑습니다. 컴퓨터활용능력이 있어야 하고 성실히 협업하는 분을 찾습니다.";
    private static final String EMPTY = "{\"requirements\": []}";

    @Autowired
    private RequirementOrganizers organizers;

    @Autowired
    private EntityManager entityManager;

    @MockitoSpyBean
    private PostingRequirementRepository requirementRepository;

    @Autowired
    private TransactionTemplate transaction;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    private final ScriptedAiClient aiClient = new ScriptedAiClient();
    private RequirementFixture fixture;
    private Long userId;

    @BeforeEach
    void setUp() {
        fixture = new RequirementFixture(entityManager, transaction, jdbcTemplate);
        userId = fixture.user();
    }

    @AfterEach
    void cleanUp() {
        fixture.cleanUp();
    }

    private Outcome organize(Long postingId) {
        return organizer(aiClient, false).organize(postingId);
    }

    private RequirementOrganizer organizer(AiClient client, boolean realPostingsEnabled) {
        return organizers.organizer(client, realPostingsEnabled, mock(PostingBodyReader.class));
    }

    @Test
    @DisplayName("수집 공고는 서버 전체 하루 상한에 닿으면 원문도 열지 않고, 가져온 공고는 상관없다")
    void collectedDailyCap() {
        Long first = fixture.crawled("https://example.com/jobs/cap-1");
        Long second = fixture.crawled("https://example.com/jobs/cap-2");
        Long imported = fixture.imported(userId, URL, BODY);
        Integer today = jdbcTemplate.queryForObject(
                "select count(*) from ai_call_logs where user_id is null and call_type = 'REQUIREMENT'"
                        + " and started_at >= current_date",
                Integer.class);
        PostingBodyReader reader = mock(PostingBodyReader.class);
        when(reader.read(anyLong(), anyString(), anyString())).thenReturn(Optional.of("지어낸 원문"));
        RequirementOrganizer organizer = organizers.organizer(aiClient, false, today + 1, reader);
        aiClient.fail(AiFailure.PROVIDER_ERROR).reply(EMPTY);

        // 실패한 호출도 센다.
        assertThat(organizer.organize(first)).isEqualTo(Outcome.FAILED);
        assertThat(organizer.organize(second)).isEqualTo(Outcome.SKIPPED);
        assertThat(organizer.organize(imported)).isEqualTo(Outcome.DONE);

        assertThat(fixture.status(second)).isEqualTo("PENDING");
        verify(reader, times(1)).read(anyLong(), anyString(), anyString());
    }

    @Test
    @DisplayName("본문을 읽어 요건, 기준, 연차를 저장하고 DONE 이 된다")
    void organizes() {
        Long postingId = fixture.imported(userId, URL, BODY);
        aiClient.reply("""
                {"minCareerYears": 3, "maxCareerYears": null, "jobCategory": "HR_ADMIN", "requirements": [
                  {"kind": "REQUIRED", "content": "컴활 자격", "skills": [{"name": "컴활", "minScore": null}],
                   "matchMode": null, "minCareerYears": 3, "minEducation": "BACHELOR", "talentTag": null},
                  {"kind": "TALENT", "content": "함께 일하는 태도", "talentTag": "협업"}
                ]}
                """);

        assertThat(organize(postingId)).isEqualTo(Outcome.DONE);

        assertThat(fixture.status(postingId)).isEqualTo("DONE");
        assertThat(fixture.requirements(postingId))
                .containsExactly("REQUIRED|컴활 자격|컴퓨터활용능력 2급|ANY|3|BACHELOR|-", "TALENT|함께 일하는 태도|-|-|-|-|협업");
        assertThat(fixture.career(postingId)).isEqualTo("3/-");
        assertThat(jobCategory(postingId)).isEqualTo("HR_ADMIN");
        assertThat(fixture.calls(postingId)).containsExactly("SUCCESS:-:" + userId + ":0");
        assertThat(aiClient.prompts()).singleElement().satisfies(prompt -> {
            assertThat(prompt.callType()).isEqualTo(AiCallType.REQUIREMENT);
            // 사용자가 고칠 수 있는 제목, 회사 이름, 마감일은 보내지 않는다.
            assertThat(prompt.content()).isEqualTo(BODY);
            assertThat(prompt.instructions())
                    .contains(
                            Arrays.stream(JobCategory.values()).map(Enum::name).toList());
        });
    }

    @Test
    @DisplayName("목록에 없는 스킬과 꼬리표는 저장하지 않고, 점수는 만점이 있는 시험에만 넣는다")
    void ignoresInventedNames() {
        Long postingId = fixture.imported(userId, URL, BODY);
        aiClient.reply("""
                {"requirements": [
                  {"kind": "REQUIRED", "content": "도구 사용", "matchMode": "ALL", "talentTag": "열정",
                   "skills": [{"name": "없는도구"}, {"name": " 토익 ", "minScore": 800}, {"name": "TOEIC"},
                              {"name": "Java", "minScore": 3}]},
                  {"kind": "PREFERRED", "content": "점수가 넘치는 값", "minCareerYears": 99,
                   "skills": [{"name": "TOEIC", "minScore": 5000}]},
                  {"kind": "PREFERRED", "content": "모르는 도구", "skills": [{"name": "없는도구"}], "matchMode": "ANY"}
                ]}
                """);

        organize(postingId);

        assertThat(fixture.requirements(postingId))
                .containsExactly(
                        "REQUIRED|도구 사용|Java,TOEIC=800|ALL|-|-|-",
                        "PREFERRED|점수가 넘치는 값|TOEIC|ANY|-|-|-",
                        "PREFERRED|모르는 도구|-|-|-|-|-");
        assertThat(jdbcTemplate.queryForObject("select count(*) from skills where name = '없는도구'", Integer.class))
                .isZero();
    }

    @ParameterizedTest
    @CsvSource({"null, 5, 0/5", "0, 0, 0/0", "0, null, 0/-", "7, 3, -/-", "99, null, -/-", "null, null, -/-"})
    @DisplayName("상한만 있거나 범위를 벗어난 연차는 저장하지 않는다")
    void careerRange(String min, String max, String expected) {
        Long postingId = fixture.imported(userId, URL, BODY);
        aiClient.reply("{\"minCareerYears\": " + min + ", \"maxCareerYears\": " + max + ", \"requirements\": []}");

        assertThat(organize(postingId)).isEqualTo(Outcome.DONE);

        assertThat(fixture.career(postingId)).isEqualTo(expected);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {"", "\"jobCategory\": null, ", "\"jobCategory\": \"\", ", "\"jobCategory\": \"ASTRONAUT\", "})
    @DisplayName("직무가 없거나 목록에 없는 값이면 비워 두고 요건은 저장한다")
    void unknownJobCategory(String field) {
        Long postingId = fixture.imported(userId, URL, BODY);
        aiClient.reply("{" + field + "\"requirements\": []}");

        assertThat(organize(postingId)).isEqualTo(Outcome.DONE);

        assertThat(jobCategory(postingId)).isNull();
    }

    @Test
    @DisplayName("이미 있는 직무는 AI 답으로 바꾸지 않는다")
    void keepsJobCategory() {
        Long postingId = fixture.imported(userId, URL, BODY);
        jdbcTemplate.update("update job_postings set job_category = 'SALES' where id = ?", postingId);
        aiClient.reply("{\"jobCategory\": \"HR_ADMIN\", \"requirements\": []}");

        assertThat(organize(postingId)).isEqualTo(Outcome.DONE);

        assertThat(jobCategory(postingId)).isEqualTo("SALES");
    }

    @Test
    @DisplayName("AI 가 실패하면 FAILED 로 남고 다시 정리할 수 있다")
    void failsAndRetries() {
        Long postingId = fixture.imported(userId, URL, BODY);
        aiClient.fail(AiFailure.PROVIDER_ERROR)
                .reply("{\"requirements\": null}")
                .reply(EMPTY);

        assertThat(organize(postingId)).isEqualTo(Outcome.FAILED);
        assertThat(fixture.status(postingId)).isEqualTo("FAILED");
        assertThat(organize(postingId)).isEqualTo(Outcome.FAILED);
        assertThat(organize(postingId)).isEqualTo(Outcome.DONE);

        assertThat(fixture.calls(postingId))
                .containsExactly(
                        "FAILED:PROVIDER_ERROR:" + userId + ":0",
                        "FAILED:INVALID_RESPONSE:" + userId + ":0",
                        "SUCCESS:-:" + userId + ":0");
    }

    @Test
    @DisplayName("요청이 너무 많다고 하면 이번 회차를 멈춘다")
    void rateLimited() {
        Long postingId = fixture.imported(userId, URL, BODY);
        aiClient.fail(AiFailure.RATE_LIMITED);

        assertThat(organize(postingId)).isEqualTo(Outcome.STOP);
    }

    @Test
    @DisplayName("저장하다 실패하면 요건이 한 줄도 남지 않는다")
    void savesTogether() {
        Long postingId = fixture.imported(userId, URL, BODY);
        aiClient.reply(requirements("첫 줄", "둘째 줄"));
        doAnswer(InvocationOnMock::callRealMethod)
                .doThrow(new IllegalStateException())
                .when(requirementRepository)
                .save(any());

        assertThat(organize(postingId)).isEqualTo(Outcome.FAILED);

        assertThat(fixture.requirements(postingId)).isEmpty();
        assertThat(fixture.calls(postingId)).containsExactly("FAILED:SAVE_FAILED:" + userId + ":0");
    }

    @Test
    @DisplayName("AI 가 연결되지 않았으면 그대로 둔다")
    void notConnected() {
        Long postingId = fixture.imported(userId, URL, BODY);

        assertThat(organizer(new DisabledAiClient(), false).organize(postingId)).isEqualTo(Outcome.SKIPPED);

        assertThat(fixture.status(postingId)).isEqualTo("PENDING");
        assertThat(fixture.calls(postingId)).isEmpty();
    }

    @Test
    @DisplayName("실제 공고를 꺼 두면 지어낸 주소가 아닌 공고는 AI 에 보내지 않는다")
    void realPostingsOff() {
        Long real = fixture.imported(userId, "https://jobs.real-company.co.kr/1", BODY);
        Long lookalike = fixture.imported(userId, "https://notexample.com/1", BODY);

        assertThat(organize(real)).isEqualTo(Outcome.SKIPPED);
        assertThat(organize(lookalike)).isEqualTo(Outcome.SKIPPED);

        assertThat(aiClient.prompts()).isEmpty();
        assertThat(fixture.status(real)).isEqualTo("PENDING");

        aiClient.reply(EMPTY);
        assertThat(organizer(aiClient, true).organize(real)).isEqualTo(Outcome.DONE);
    }

    @Test
    @DisplayName("같은 주소를 이미 정리했으면 AI 를 다시 부르지 않고 요건만 복사한다")
    void reusesAnalyzedUrl() {
        String url = "https://example.com/jobs/shared";
        Long first = fixture.imported(userId, url, BODY);
        aiClient.reply("""
                {"minCareerYears": 1, "jobCategory": "HR_ADMIN", "requirements": [
                  {"kind": "REQUIRED", "content": "컴활 자격", "skills": [{"name": "컴활", "minScore": null}]},
                  {"kind": "TALENT", "content": "함께 일하는 태도", "talentTag": "협업"}
                ]}
                """);
        organize(first);
        Long otherUser = fixture.user();
        Long second = fixture.imported(otherUser, url, "다른 사람이 읽은 본문");

        // 연결이 없고 실제 공고를 꺼 두어도 복사는 AI 를 부르지 않으므로 된다.
        assertThat(organizer(new DisabledAiClient(), false).organize(second)).isEqualTo(Outcome.DONE);

        assertThat(fixture.requirements(second))
                .isEqualTo(fixture.requirements(first))
                .hasSize(2);
        assertThat(fixture.career(second)).isEqualTo("1/-");
        assertThat(jobCategory(second)).isEqualTo("HR_ADMIN");
        assertThat(fixture.calls(second)).isEmpty();
        assertThat(aiClient.prompts()).hasSize(1);
        assertThat(jdbcTemplate.queryForObject(
                        "select description from job_postings where id = ?", String.class, second))
                .isEqualTo("다른 사람이 읽은 본문");
    }

    private static final String LONG_BODY = "지원 자격은 다음과 같습니다. 사내 총무 업무를 삼 년 이상 맡아 비품과 자산을 직접 관리해 본 경험이 있는 분";

    @ParameterizedTest
    @ValueSource(
            strings = {
                // 긴 문장을 그대로
                "사내 총무 업무를 삼 년 이상 맡아 비품과 자산을 직접 관리해 본 경험이 있는 분",
                // 원문을 여러 항목으로 나눠, 순서를 바꿔
                "비품과 자산을 직접 관리해 본 경험이|사내 총무 업무를 삼 년 이상 맡아|있는 분",
                "문의는 hr@example.com",
                "문의는 010-1234-5678",
                "문의는 +82 10 1234 5678",
                "문의는 +82-10-1234-5678"
            })
    @DisplayName("저장한 본문의 답도 원문을 옮겼거나 연락처가 있으면 남기지도 복사하지도 않는다")
    void checksStoredBodyAnswers(String contents) {
        String url = "https://example.com/jobs/checked";
        Long first = fixture.imported(userId, url, LONG_BODY);
        aiClient.reply(requirements(contents.split("\\|", -1)));

        assertThat(organize(first)).isEqualTo(Outcome.FAILED);

        assertThat(fixture.requirements(first)).isEmpty();
        Long second = fixture.imported(fixture.user(), url, LONG_BODY);
        assertThat(organizer(new DisabledAiClient(), false).organize(second)).isEqualTo(Outcome.SKIPPED);
        assertThat(fixture.requirements(second)).isEmpty();
    }

    private static String requirements(String... contents) {
        return Arrays.stream(contents)
                .map(content -> "{\"kind\": \"REQUIRED\", \"content\": \"" + content + "\"}")
                .collect(Collectors.joining(", ", "{\"requirements\": [", "]}"));
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    @DisplayName("AI 를 기다리는 사이에 공고가 바뀌면 답이든 실패든 버리고 PENDING 으로 둔다")
    void discardsAnswerForChangedPosting(boolean succeeds) {
        Long postingId = fixture.imported(userId, URL, BODY);
        aiClient.then(prompt -> {
            changeContent(postingId, "b");
            if (!succeeds) {
                throw new AiCallException(AiFailure.PROVIDER_ERROR);
            }
            return new AiReply(requirements("바뀌기 전 요건"), ScriptedAiClient.MODEL, 1, 1);
        });

        organize(postingId);

        assertThat(fixture.status(postingId)).isEqualTo("PENDING");
        assertThat(fixture.requirements(postingId)).isEmpty();
    }

    @Test
    @DisplayName("세 번 실패한 공고는 더 부르지 않고, 내용이 바뀌면 다시 세 번 해 본다")
    void threeFailuresPerVersion() {
        Long postingId = fixture.imported(userId, URL, BODY);
        for (int i = 0; i < 6; i++) {
            aiClient.fail(AiFailure.PROVIDER_ERROR);
        }
        for (int i = 0; i < 4; i++) {
            organize(postingId);
        }
        assertThat(aiClient.prompts()).hasSize(3);

        changeContent(postingId, "c");
        for (int i = 0; i < 4; i++) {
            organize(postingId);
        }
        assertThat(aiClient.prompts()).hasSize(6);
    }

    @Test
    @DisplayName("바쁘다는 실패는 세 번에 넣지 않는다")
    void rateLimitDoesNotUseUpTries() {
        Long postingId = fixture.imported(userId, URL, BODY);
        for (int i = 0; i < 4; i++) {
            aiClient.fail(AiFailure.RATE_LIMITED);
            organize(postingId);
        }
        assertThat(aiClient.prompts()).hasSize(4);
    }

    // 수집이 바뀐 값을 저장할 때처럼 해시를 바꾼다.
    private void changeContent(Long postingId, String hash) {
        jdbcTemplate.update(
                "update job_postings set content_hash = ?, requirement_status = 'PENDING' where id = ?",
                hash.repeat(64),
                postingId);
    }

    @Test
    @DisplayName("경로와 쿼리의 대소문자가 다른 주소의 요건은 복사하지 않고, 호스트의 대소문자만 다르면 복사한다")
    void reusesOnlyTheSameAddress() {
        Long first = fixture.imported(userId, "https://example.com/jobs/Ab?id=Q", BODY);
        aiClient.reply(requirements("첫 공고 요건")).reply(requirements("다른 경로 요건")).reply(requirements("다른 쿼리 요건"));
        organize(first);
        Long path = fixture.imported(fixture.user(), "https://example.com/jobs/ab?id=Q", BODY);
        Long query = fixture.imported(fixture.user(), "https://example.com/jobs/Ab?id=q", BODY);
        Long host = fixture.imported(fixture.user(), "HTTPS://Example.COM/jobs/Ab?id=Q", BODY);

        organize(path);
        organize(query);
        organize(host);

        assertThat(aiClient.prompts()).hasSize(3);
        assertThat(fixture.requirements(path)).containsExactly("REQUIRED|다른 경로 요건|-|-|-|-|-");
        assertThat(fixture.requirements(query)).containsExactly("REQUIRED|다른 쿼리 요건|-|-|-|-|-");
        assertThat(fixture.requirements(host)).isEqualTo(fixture.requirements(first));
    }

    private String jobCategory(Long postingId) {
        return jdbcTemplate.queryForObject(
                "select job_category from job_postings where id = ?", String.class, postingId);
    }
}
