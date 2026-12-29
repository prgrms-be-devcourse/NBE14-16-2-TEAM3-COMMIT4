package com.back.domain.posting.requirement;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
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
import com.back.domain.posting.crawl.CollectedPosting;
import com.back.domain.posting.crawl.PostingBodyReader;
import com.back.domain.posting.crawl.PostingSaver;
import com.back.domain.posting.repository.PostingRequirementRepository;
import com.back.domain.posting.requirement.RequirementOrganizer.Outcome;
import com.back.domain.reference.entity.Education;
import com.back.domain.reference.entity.JobCategory;
import com.back.support.IntegrationTest;
import com.back.support.RequirementFixture;
import com.back.support.RequirementOrganizers;
import com.back.support.ScriptedAiClient;
import jakarta.persistence.EntityManager;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.LockSupport;
import java.util.stream.Collectors;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.invocation.InvocationOnMock;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Import;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.support.TransactionTemplate;

@IntegrationTest
@ExtendWith(OutputCaptureExtension.class)
@Import(RequirementOrganizers.class)
class RequirementOrganizerTest {

    private static final String URL = "https://example.com/jobs/organize";
    private static final String BODY = "총무를 뽑습니다. 컴퓨터활용능력이 있어야 하고 성실히 협업하는 분을 찾습니다.";
    private static final String EMPTY = "{\"requirements\": []}";
    private static final String BACHELOR =
            "{\"requirements\": [{\"kind\": \"REQUIRED\", \"content\": \"대학 졸업\", \"minEducation\": \"BACHELOR\"}]}";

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

    @Autowired
    private StringRedisTemplate redis;

    @Autowired
    private PostingSaver saver;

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
        redis.delete(redis.keys("requirement:ai-*"));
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
        assertThat(organizer.organize(first)).isEqualTo(Outcome.STOP);
        assertThat(organizer.organize(second)).isEqualTo(Outcome.SKIPPED);
        assertThat(organizer.organize(imported)).isEqualTo(Outcome.DONE);

        assertThat(fixture.status(second)).isEqualTo("PENDING");
        verify(reader, times(1)).read(anyLong(), anyString(), anyString());
    }

    @Test
    @DisplayName("수집 때 코드로 넣은 학력 요건은 AI 가 정리해도 남고, AI 가 낸 학력 기준은 겹쳐 세지 않는다")
    void keepsCollectedEducation() {
        Long postingId = fixture.crawled("https://example.com/jobs/education");
        jdbcTemplate.update(
                "insert into posting_requirements (posting_id, kind, content, min_education, sort_order)"
                        + " values (?, 'REQUIRED', '학력: 고졸 이상', 'HIGH', -1)",
                postingId);
        PostingBodyReader reader = mock(PostingBodyReader.class);
        when(reader.read(anyLong(), anyString(), anyString())).thenReturn(Optional.of("지어낸 자격 글"));
        aiClient.reply("""
                {"requirements": [{"kind": "REQUIRED", "content": "대학 졸업", "minEducation": "BACHELOR"}]}
                """);

        assertThat(organizers.organizer(aiClient, false, reader).organize(postingId))
                .isEqualTo(Outcome.DONE);

        assertThat(fixture.requirements(postingId))
                .containsExactly("REQUIRED|학력: 고졸 이상|-|-|-|HIGH|-", "REQUIRED|대학 졸업|-|-|-|-|-");
    }

    @Test
    @DisplayName("수집 공고의 글은 담당자 이름, 전화번호, 이메일을 빼고 보낸다")
    void removesContactsBeforeSending() {
        Long postingId = fixture.crawled("https://example.com/jobs/contacts");
        PostingBodyReader reader = mock(PostingBodyReader.class);
        when(reader.read(anyLong(), anyString(), anyString())).thenReturn(Optional.of("""
                ○ 사서 자격증 소지자 (홍길동 주무관 02-123-4567, hong.gd@inst.or.kr)
                ○ 문의: 인사팀 김영희 주임
                ○ 담당자 최민수 과장
                ○ 채용 문의 박철수 ☎ 1588-1234
                ○ 이영수 대리(031)555-6666, 010 1234 5678(정하늘), +82-10-9999-8888
                ○ 지원서 hr@inst.go.kr
                ○ 담당자 남궁민수
                ○ 문의 선우하늘.
                ○ 2026.01.02 ~ 2026.12.31 근무 가능자
                ○ 경력 3년 이상 팀장 경력 우대, 담당 업무 경험자
                """));
        aiClient.reply(EMPTY);

        assertThat(organizers.organizer(aiClient, false, reader).organize(postingId))
                .isEqualTo(Outcome.DONE);

        assertThat(aiClient.prompts())
                .singleElement()
                .satisfies(prompt -> assertThat(prompt.content())
                        .doesNotContain("홍길동", "김영희", "최민수", "박철수", "이영수", "정하늘", "남궁민수", "선우하늘")
                        .doesNotContain("123-4567", "1588", "555-6666", "1234 5678", "9999", "@", "hong", "inst.")
                        .contains("총무 담당자", "사서 자격증 소지자", "2026.01.02 ~ 2026.12.31 근무 가능자")
                        .contains("경력 3년 이상 팀장 경력 우대, 담당 업무 경험자"));
    }

    @ParameterizedTest
    @EnumSource(
            value = AiFailure.class,
            names = {"PROVIDER_ERROR", "TIMEOUT"})
    @DisplayName("한 공고만 계속 AI 오류가 나면 세 번 뒤에는 하루 동안 건너뛰어 뒤 공고가 밀리지 않는다")
    void stopsRetryingOnePostingForADay(AiFailure failure) {
        Long postingId = fixture.imported(userId, URL, BODY);
        aiClient.fail(failure).fail(failure).fail(failure);

        for (int i = 0; i < 3; i++) {
            assertThat(organize(postingId)).isEqualTo(Outcome.STOP);
        }
        assertThat(organize(postingId)).isEqualTo(Outcome.SKIPPED);

        assertThat(aiClient.prompts()).hasSize(3);
        assertThat(redis.getExpire("requirement:ai-error:" + postingId)).isBetween(1L, 86_400L);
    }

    @Test
    @DisplayName("저장이 계속 실패하면 세 번 뒤에는 AI 를 부르지 않는다")
    void stopsRetryingSaveFailure() {
        Long postingId = fixture.imported(userId, URL, BODY);
        doThrow(new IllegalStateException()).when(requirementRepository).save(any());
        for (int i = 0; i < 3; i++) {
            aiClient.reply(requirements("첫 줄"));
            assertThat(organize(postingId)).isEqualTo(Outcome.FAILED);
        }

        assertThat(organize(postingId)).isEqualTo(Outcome.SKIPPED);

        assertThat(aiClient.prompts()).hasSize(3);
    }

    @Test
    @DisplayName("무료 한도에 걸리면 그 회차는 멈추고, 몇 번이 걸려도 다음 회차에 이어 간다")
    void resumesAfterRateLimit() {
        Long postingId = fixture.imported(userId, URL, BODY);
        for (int i = 0; i < 4; i++) {
            aiClient.fail(AiFailure.RATE_LIMITED);
            assertThat(organize(postingId)).isEqualTo(Outcome.STOP);
        }
        aiClient.reply(EMPTY);

        assertThat(organize(postingId)).isEqualTo(Outcome.DONE);
    }

    @Test
    @DisplayName("원문을 세 번 읽지 못한 공고는 그 기록이 남는 동안 원문도 행 잠금도 다시 쓰지 않는다")
    void skipsAfterGivingUp() {
        Long postingId = fixture.crawled("https://example.com/jobs/gave-up");
        PostingBodyReader reader = mock(PostingBodyReader.class);
        // 이번 읽기가 세 번째 실패다.
        when(reader.read(anyLong(), anyString(), anyString())).thenAnswer(invocation -> {
            when(reader.gaveUp(postingId)).thenReturn(true);
            return Optional.empty();
        });
        RequirementOrganizer organizer = organizers.organizer(aiClient, false, reader);

        assertThat(organizer.organize(postingId)).isEqualTo(Outcome.SKIPPED);
        assertThat(fixture.status(postingId)).isEqualTo("FAILED");

        // 잠금을 잡고 다시 적으면 FAILED 로 돌아간다.
        jdbcTemplate.update("update job_postings set requirement_status = 'PENDING' where id = ?", postingId);
        assertThat(organizer.organize(postingId)).isEqualTo(Outcome.SKIPPED);

        assertThat(fixture.status(postingId)).isEqualTo("PENDING");
        verify(reader, times(1)).read(anyLong(), anyString(), anyString());
    }

    private RequirementOrganizer reading(Long postingId, String text) {
        PostingBodyReader reader = mock(PostingBodyReader.class);
        when(reader.read(anyLong(), anyString(), anyString())).thenReturn(Optional.of(text));
        return organizers.organizer(aiClient, false, reader);
    }

    @Test
    @DisplayName("직급이 붙은 이름과 다른 붙임표의 전화번호는 빼고, 요건은 남긴다")
    void removesNamesAndKeepsRequirements() {
        Long postingId = fixture.crawled("https://example.com/jobs/names");
        aiClient.reply(EMPTY);

        reading(postingId, """
                홍길동 팀장
                문의 홍길동 팀장
                ○ 인사팀 홍길동 팀장 ☎ 02-1234-5678
                ○ 접수 02\u20111234\u20115678
                ○ 문의: 홍길동 / 지원자격: 간호사 면허 필수
                ○ 토익 800(필수)
                ○ 개발 팀장 경력 3년
                ○ 고객 문의 응대.
                ○ 유사 업무 담당자 우대
                홍길동 팀장: 채용 관련 안내
                홍길동 팀장： 서류 접수
                ○ 전문의: 내과 필수
                ○ 채용문의: 남궁민수
                ○ 지원문의 선우하늘.
                ○ 내과 전문의 자격
                """).organize(postingId);

        assertThat(aiClient.prompts())
                .singleElement()
                .satisfies(prompt -> assertThat(prompt.content())
                        .doesNotContain("홍길동", "남궁민수", "선우하늘", "1234", "5678")
                        .contains("지원자격: 간호사 면허 필수", "토익 800(필수)", "개발 팀장 경력 3년", "고객 문의 응대", "담당자 우대")
                        .contains("채용 관련 안내", "서류 접수", "전문의: 내과 필수", "내과 전문의 자격"));
    }

    @Test
    @DisplayName("연락처를 지우고 남는 글이 없으면 AI 를 부르지 않는다")
    void doesNotAskWhenNothingIsLeft() {
        Long postingId = fixture.crawled("https://example.com/jobs/only-contacts");

        assertThat(reading(postingId, "담당자: 홍길동\n○ ☎ 02-1234-5678").organize(postingId))
                .isEqualTo(Outcome.SKIPPED);

        assertThat(aiClient.prompts()).isEmpty();
        assertThat(fixture.status(postingId)).isEqualTo("FAILED");
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "홍길동 팀장",
                "문의 홍길동 팀장",
                "접수 1588-1234",
                "접수 02\u20111234\u20115678",
                "홍길동 팀장: 채용 관련 안내",
                "채용문의: 홍길동",
                "담당: 홍길동에게 자격증 제출"
            })
    @DisplayName("답에 이름이나 전화번호가 있으면 저장하지 않는다")
    void rejectsContactsInAnswer(String content) {
        Long postingId = fixture.imported(userId, URL, BODY);
        aiClient.reply(requirements(content));

        assertThat(organize(postingId)).isEqualTo(Outcome.FAILED);

        assertThat(fixture.requirements(postingId)).isEmpty();
    }

    @Test
    @DisplayName("AI 에 주는 지시에 원문과 겹쳐 답이 버려지는 글자 수를 알린다")
    void tellsCopyLimit() {
        Long postingId = fixture.imported(userId, URL, BODY);
        aiClient.reply(EMPTY);

        organize(postingId);

        assertThat(aiClient.prompts())
                .singleElement()
                .satisfies(prompt -> assertThat(prompt.instructions()).contains("31자 이상 이어서 같으면", "여러 항목에 나눠", "80자"));
    }

    @Test
    @DisplayName("AI 에 주는 지시에 기술 이름, 영문 약어, 숫자는 공고에 적힌 표기대로 쓰라고 알린다")
    void tellsToKeepNamesAndNumbers() {
        Long postingId = fixture.imported(userId, URL, BODY);
        aiClient.reply(EMPTY);

        organize(postingId);

        assertThat(aiClient.prompts())
                .singleElement()
                .satisfies(prompt -> assertThat(prompt.instructions())
                        .contains(
                                "기술, 제품, 자격증, 기관 이름과 영문 약어, 숫자는 공고에 적힌 표기 그대로 쓰고",
                                "한글로 풀어 적지 않는다(예: SQL, Python, 3년)"));
    }

    @Test
    @DisplayName("AI 에 주는 지시에 겹침 기준보다 긴 이름은 짧은 표기로 쓰라고 알린다")
    void tellsToShortenLongNames() {
        Long postingId = fixture.imported(userId, URL, BODY);
        aiClient.reply(EMPTY);

        organize(postingId);

        assertThat(aiClient.prompts())
                .singleElement()
                .satisfies(prompt ->
                        assertThat(prompt.instructions()).contains("이름 하나가 31자 이상이면 공고에 있는 짧은 표기나 줄인 이름으로 쓴다"));
    }

    @Test
    @DisplayName("버린 답은 걸린 항목마다 공고 번호, 검사 이름, 항목 번호, 겹친 글자 수를 남기고 글은 남기지 않는다")
    void logsWhyAnswerWasRejected(CapturedOutput output) {
        // 띄어쓰기를 빼면 40글자다.
        String copied = "가나다라마바사아자차 카타파하거너더러머버 서어저처커터퍼허고노 도로모보소오조초코토";
        String tooLong = "긴문장표시" + "길".repeat(80);
        Long postingId = fixture.imported(userId, URL, BODY + "\n" + copied + "입니다");
        aiClient.reply(requirements("통과하는 항목", tooLong, "문의 홍길동 팀장", copied, copied + "길".repeat(50)));

        assertThat(organize(postingId)).isEqualTo(Outcome.FAILED);

        assertThat(output)
                .contains(
                        "공고=" + postingId + ", 검사=TOO_LONG, 항목=[1], 겹친 글자=-",
                        "공고=" + postingId + ", 검사=CONTACT, 항목=[2], 겹친 글자=-",
                        "공고=" + postingId + ", 검사=COPIED, 항목=[3], 겹친 글자=40",
                        "공고=" + postingId + ", 검사=TOO_LONG, 항목=[4], 겹친 글자=-",
                        "공고=" + postingId + ", 검사=COPIED, 항목=[4], 겹친 글자=40")
                .doesNotContain("긴문장표시", "홍길동", "가나다라", "통과하는 항목", "총무를 뽑습니다");
    }

    @Test
    @DisplayName("여러 항목에 나눠 옮긴 답은 이어진 항목 번호와 겹친 글자 수를 남긴다")
    void logsItemsCopiedTogether(CapturedOutput output) {
        // 띄어쓰기를 빼면 20글자씩, 이어서 40글자다.
        String first = "가나다라마바사아자차 카타파하거너더러머버";
        String second = "서어저처커터퍼허고노 도로모보소오조초코토";
        Long postingId = fixture.imported(userId, URL, BODY + "\n" + first + " " + second + "입니다");
        aiClient.reply(requirements(first, "통과하는 항목", second));

        assertThat(organize(postingId)).isEqualTo(Outcome.FAILED);

        assertThat(output)
                .contains("공고=" + postingId + ", 검사=COPIED_TOGETHER, 항목=[0, 2], 겹친 글자=40")
                .doesNotContain("가나다라", "서어저처", "통과하는 항목");
    }

    @ParameterizedTest
    @CsvSource(
            delimiter = ';',
            quoteCharacter = '`',
            value = {
                // 칸에 정해 둔 값이 아닌 것
                "`{\"requirements\": [{\"kind\": \"REQUIRED\", \"content\": \"가\"}, {\"kind\": \"답표시\", \"content\": \"나\"}]}`;`검사=InvalidFormatException, 칸=requirements[1].kind`",
                "`{\"minCareerYears\": \"답표시\", \"requirements\": []}`;`검사=InvalidFormatException, 칸=minCareerYears`",
                // 중간에 끊긴 JSON
                "`{\"requirements\": [{\"kind\": \"REQUIRED\", \"content\": \"답표시`;`검사=UnexpectedEndOfInputException, 칸=requirements[0].content`",
                "`답표시`;`검사=StreamReadException, 칸=-`",
                "`[\"답표시\"]`;`검사=MismatchedInputException, 칸=-`",
                "`null`;`검사=NO_ANSWER, 칸=-`",
                // 읽었지만 모양 검사에 걸린 것
                "`{\"requirements\": [{\"kind\": \"REQUIRED\", \"content\": \" \"}]}`;`검사=NotBlank, 칸=requirements[0].content`",
                "`{\"답표시\": 1}`;`검사=NotNull, 칸=requirements`"
            })
    @DisplayName("읽지 못했거나 모양이 틀린 답은 공고 번호, 검사 이름, 칸 경로를 남기고 답의 글은 남기지 않는다")
    void logsWhereAnswerWasUnreadable(String json, String reason, CapturedOutput output) {
        Long postingId = fixture.imported(userId, URL, BODY);
        aiClient.reply(json);

        assertThat(organize(postingId)).isEqualTo(Outcome.FAILED);

        assertThat(output).contains("공고=" + postingId + ", " + reason).doesNotContain("답표시");
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "개발 팀장 경력 3년",
                "토익 800(필수)",
                "3\u20135년 경력",
                "고객 문의 응대",
                "유사 업무 담당자 우대",
                "전문의: 내과 필수",
                "내과 전문의 자격",
                "담당 업무: 회계 결산"
            })
    @DisplayName("이름이나 연락처가 아닌 요건은 저장한다")
    void keepsOrdinaryAnswer(String content) {
        Long postingId = fixture.imported(userId, URL, BODY);
        aiClient.reply(requirements(content));

        assertThat(organize(postingId)).isEqualTo(Outcome.DONE);
    }

    @Test
    @DisplayName("다시 수집하는 사이에 AI 가 저장해도 학력 기준은 하나만 남는다")
    void educationWhileOrganizing() {
        String url = "https://example.com/jobs/education-race";
        Long postingId = fixture.crawled(url);
        aiClient.reply(BACHELOR);
        RequirementOrganizer organizer = reading(postingId, "지어낸 자격 글");

        transaction.executeWithoutResult(status -> {
            // 다시 수집하는 트랜잭션이 AI 저장 전에 이미 읽기를 시작한다.
            jdbcTemplate.queryForObject("select count(*) from posting_requirements", Integer.class);
            assertThat(CompletableFuture.supplyAsync(() -> organizer.organize(postingId))
                            .join())
                    .isEqualTo(Outcome.DONE);
            saver.save(collectedWithEducation(url));
        });

        assertThat(educations(postingId)).containsExactly("-1:HIGH", "0:-");
    }

    @Test
    @DisplayName("AI 가 저장하는 중이면 학력을 넣는 쪽이 기다렸다가 AI 의 학력 기준을 비운다")
    void educationWaitsForOrganizer() throws Exception {
        String url = "https://example.com/jobs/education-lock";
        Long postingId = fixture.crawled(url);
        CountDownLatch locked = new CountDownLatch(1);

        CompletableFuture<Void> organizing =
                CompletableFuture.runAsync(() -> transaction.executeWithoutResult(status -> {
                    jdbcTemplate.queryForObject(
                            "select id from job_postings where id = ? for update", Long.class, postingId);
                    jdbcTemplate.update(
                            "insert into posting_requirements (posting_id, kind, content, min_education, sort_order)"
                                    + " values (?, 'REQUIRED', '대학 졸업', 'BACHELOR', 0)",
                            postingId);
                    locked.countDown();
                    LockSupport.parkNanos(Duration.ofSeconds(1).toNanos());
                }));
        assertThat(locked.await(10, TimeUnit.SECONDS)).isTrue();

        saver.save(collectedWithEducation(url));
        organizing.get(10, TimeUnit.SECONDS);

        assertThat(educations(postingId)).containsExactly("-1:HIGH", "0:-");
    }

    private static CollectedPosting collectedWithEducation(String url) {
        return new CollectedPosting("시험회사", "총무 담당자", null, null, null, url, null, Education.HIGH);
    }

    /** "순서:학력" 한 줄씩. */
    private List<String> educations(Long postingId) {
        return jdbcTemplate.queryForList(
                "select concat(sort_order, ':', ifnull(min_education, '-')) from posting_requirements"
                        + " where posting_id = ? order by sort_order",
                String.class,
                postingId);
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

        assertThat(organize(postingId)).isEqualTo(Outcome.STOP);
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
    }

    @Test
    @DisplayName("실제 공고를 켜면 수집한 공고와 가져온 공고를 모두 AI 에 보낸다")
    void collectedAndImportedPostingsWhenOn() {
        String alio = "https://job.alio.go.kr/recruitview.do?idx=";
        Long company = fixture.crawled("https://jobs.real-company.co.kr/on-1");
        Long imported = fixture.imported(userId, "https://jobs.real-company.co.kr/on-2", BODY);
        Long publicPosting = fixture.crawled(alio + "9000002");
        PostingBodyReader reader = mock(PostingBodyReader.class);
        when(reader.read(anyLong(), anyString(), anyString())).thenReturn(Optional.of("지어낸 자격 글"));
        RequirementOrganizer organizer = organizers.organizer(aiClient, true, reader);
        aiClient.reply(EMPTY).reply(EMPTY).reply(EMPTY);

        assertThat(organizer.targets().ids()).contains(company, imported, publicPosting);
        for (Long postingId : List.of(company, imported, publicPosting)) {
            assertThat(organizer.organize(postingId)).isEqualTo(Outcome.DONE);
        }

        assertThat(aiClient.prompts()).hasSize(3);
        // 가져온 공고는 저장해 둔 본문을 쓰고 원문을 다시 열지 않는다.
        verify(reader, times(2)).read(anyLong(), anyString(), anyString());
    }

    @Test
    @DisplayName("띄어 적은 메일과 옆의 이름은 AI 에 보내지 않고, 답에 있으면 저장하지 않는다")
    void spacedEmailIsNeitherSentNorStored() {
        String contact = "채용팀 홍길동 jobs @ sample.co.kr";
        Long postingId = fixture.imported(userId, URL, BODY + "\n" + contact);
        aiClient.reply(requirements(contact));

        assertThat(organize(postingId)).isEqualTo(Outcome.FAILED);

        assertThat(aiClient.prompts())
                .singleElement()
                .satisfies(prompt -> assertThat(prompt.content()).doesNotContain("홍길동", "jobs", "sample"));
        assertThat(fixture.requirements(postingId)).isEmpty();
    }

    @Test
    @DisplayName("가져온 공고의 담당자 이름과 연락처는 빼고 보내고, 저장한 본문은 그대로 둔다")
    void removesContactFromImportedPosting() {
        String body = BODY + "\n담당자: 홍길동\n문의 02-123-4567, hong@real-company.co.kr";
        Long imported = fixture.imported(userId, "https://jobs.real-company.co.kr/contact", body);
        aiClient.reply(EMPTY);

        assertThat(organizer(aiClient, true).organize(imported)).isEqualTo(Outcome.DONE);

        assertThat(aiClient.prompts())
                .singleElement()
                .satisfies(prompt ->
                        assertThat(prompt.content()).contains("컴퓨터활용능력").doesNotContain("홍길동", "02-123-4567", "hong@"));
        assertThat(jdbcTemplate.queryForObject(
                        "select description from job_postings where id = ?", String.class, imported))
                .isEqualTo(body);
    }

    @Test
    @DisplayName("같은 주소를 이미 정리했으면 AI 를 다시 부르지 않고 요건만 복사한다")
    void reusesAnalyzedUrl() {
        String url = "https://example.com/jobs/shared";
        Long first = fixture.imported(userId, url, BODY);
        hash(first, "a");
        aiClient.reply("""
                {"minCareerYears": 1, "jobCategory": "HR_ADMIN", "requirements": [
                  {"kind": "REQUIRED", "content": "컴활 자격", "skills": [{"name": "컴활", "minScore": null}]},
                  {"kind": "TALENT", "content": "함께 일하는 태도", "talentTag": "협업"}
                ]}
                """);
        organize(first);
        Long otherUser = fixture.user();
        Long second = fixture.imported(otherUser, url, "다른 사람이 읽은 본문");
        hash(second, "a");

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

    @ParameterizedTest
    @EnumSource(
            value = AiFailure.class,
            names = {"INVALID_RESPONSE", "REFUSED", "TRUNCATED"})
    @DisplayName("공고 탓 실패는 세 번까지만 해 보고, 내용이 바뀌면 다시 세 번 해 본다")
    void threeFailuresPerVersion(AiFailure failure) {
        Long postingId = fixture.imported(userId, URL, BODY);
        for (int i = 0; i < 6; i++) {
            aiClient.fail(failure);
        }
        assertThat(organize(postingId)).isEqualTo(Outcome.FAILED);
        for (int i = 0; i < 3; i++) {
            organize(postingId);
        }
        assertThat(aiClient.prompts()).hasSize(3);

        changeContent(postingId, "c");
        for (int i = 0; i < 4; i++) {
            organize(postingId);
        }
        assertThat(aiClient.prompts()).hasSize(6);
    }

    @ParameterizedTest
    @EnumSource(
            value = AiFailure.class,
            names = {"TIMEOUT", "PROVIDER_ERROR", "RATE_LIMITED"})
    @DisplayName("AI 쪽 실패는 세 번에 넣지 않고 이번 회차를 멈춘다")
    void serviceFailuresDoNotUseUpTries(AiFailure failure) {
        Long postingId = fixture.imported(userId, URL, BODY);
        for (int i = 0; i < 3; i++) {
            aiClient.fail(failure);
            assertThat(organize(postingId)).isEqualTo(Outcome.STOP);
        }
        assertThat(fixture.status(postingId)).isEqualTo("FAILED");

        // 하루가 지난 것처럼 한다. 30일 동안 빠지지 않는다.
        redis.delete("requirement:ai-error:" + postingId);
        aiClient.reply(EMPTY);
        assertThat(organize(postingId)).isEqualTo(Outcome.DONE);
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
        hash(first, "a");
        organize(first);
        Long path = fixture.imported(fixture.user(), "https://example.com/jobs/ab?id=Q", BODY);
        Long query = fixture.imported(fixture.user(), "https://example.com/jobs/Ab?id=q", BODY);
        Long host = fixture.imported(fixture.user(), "HTTPS://Example.COM/jobs/Ab?id=Q", BODY);
        List.of(first, path, query, host).forEach(id -> hash(id, "a"));

        organize(path);
        organize(query);
        organize(host);

        assertThat(aiClient.prompts()).hasSize(3);
        assertThat(fixture.requirements(path)).containsExactly("REQUIRED|다른 경로 요건|-|-|-|-|-");
        assertThat(fixture.requirements(query)).containsExactly("REQUIRED|다른 쿼리 요건|-|-|-|-|-");
        assertThat(fixture.requirements(host)).isEqualTo(fixture.requirements(first));
    }

    @ParameterizedTest
    @CsvSource({"a, b", "a, null", "null, a", "null, null"})
    @DisplayName("주소가 같아도 내용 해시가 다르거나 비어 있으면 복사하지 않고 새로 정리한다")
    void doesNotCopyOtherContent(String sourceHash, String targetHash) {
        String url = "https://example.com/jobs/changed";
        Long first = fixture.imported(userId, url, BODY);
        hash(first, sourceHash);
        aiClient.reply(requirements("예전 요건")).reply(requirements("새 요건"));
        organize(first);
        Long second = fixture.imported(fixture.user(), url, BODY);
        hash(second, targetHash);

        assertThat(organize(second)).isEqualTo(Outcome.DONE);

        assertThat(fixture.requirements(second)).containsExactly("REQUIRED|새 요건|-|-|-|-|-");
        assertThat(aiClient.prompts()).hasSize(2);
    }

    @Test
    @DisplayName("긴 문장이 20자 이하 줄로 끊겨 온 글을 줄마다 옮긴 답은 버린다")
    void rejectsCopiedShortLines() {
        String body = "전국 지점의 비품 구매 계획을\n세우고 협력 업체와 단가를\n조정하며 분기마다 재고를\n점검해 본 경험이 있는 분";
        Long postingId = fixture.imported(userId, URL, body);
        aiClient.reply(requirements(body.split("\n")));

        assertThat(organize(postingId)).isEqualTo(Outcome.FAILED);

        assertThat(fixture.requirements(postingId)).isEmpty();
    }

    @Test
    @DisplayName("수집한 공고의 자격 글은 표시 없이 줄만 나뉘어도 항목을 그대로 답할 수 있다")
    void keepsCollectedLinesWithoutMarks() {
        Long postingId = fixture.crawled("https://example.com/jobs/plain-lines");
        String body = "지원 자격:\n운전면허 1종 보통 소지자\n관련 분야 경력 3년 이상\n컴퓨터활용능력 2급 이상";
        aiClient.reply(requirements("운전면허 1종 보통 소지자", "관련 분야 경력 3년 이상", "컴퓨터활용능력 2급 이상"));

        assertThat(reading(postingId, body).organize(postingId)).isEqualTo(Outcome.DONE);

        assertThat(fixture.requirements(postingId)).hasSize(3);
    }

    @Test
    @DisplayName("가져온 공고도 표시 없이 줄만 나뉜 항목을 그대로 답할 수 있다")
    void keepsImportedLinesWithoutMarks() {
        String body = "지원 자격:\n운전면허 1종 보통 소지자\n관련 분야 경력 3년 이상\n컴퓨터활용능력 2급 이상";
        Long postingId = fixture.imported(userId, URL, body);
        aiClient.reply(requirements("운전면허 1종 보통 소지자", "관련 분야 경력 3년 이상", "컴퓨터활용능력 2급 이상"));

        assertThat(organize(postingId)).isEqualTo(Outcome.DONE);

        assertThat(fixture.requirements(postingId)).hasSize(3);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "전국 지점의 비품 구매 계획을\n세우고 협력 업체와 단가를\n조정하며 분기마다 재고를\n점검해 본 경험이 있는 분",
                "전국 지점의 비품 구매 계획,\n협력 업체 단가 조정 및\n분기마다 재고 점검까지\n직접 맡아 본 경험이 있는 분"
            })
    @DisplayName("수집한 공고에서 한 문장이 줄로 나뉜 것을 줄마다 옮긴 답은 버린다")
    void rejectsCopiedSentenceBrokenIntoCollectedLines(String sentence) {
        Long postingId = fixture.crawled("https://example.com/jobs/broken-lines");
        aiClient.reply(requirements(sentence.split("\n")));

        assertThat(reading(postingId, "지원 자격:\n" + sentence).organize(postingId))
                .isEqualTo(Outcome.FAILED);

        assertThat(fixture.requirements(postingId)).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "식품 제조업 공장의 원가 관리 및 결산 평가",
                "여러 부서의 연간 예산 편성과 집행 협의",
                "정부 지원 사업의 비용 정산과 결과 보고",
                "지원 동기와 경력을 담은 국문 자기소개서",
                "산업 디자인 또는 시각 디자인 관련 학과",
                "공공 부문 정보화 사업을 맡아 거둔 성과",
                "전국 단위의 학술 대회 운영과 진행 회의",
                "신입 사원 직무 교육 과정의 기획과 강의"
            })
    @DisplayName("글머리표 없는 항목이 조사와 같은 글자로 끝나는 낱말이면 다음 줄과 따로 본다")
    void keepsUnmarkedItemsEndingWithNouns(String item) {
        Long postingId = fixture.crawled("https://example.com/jobs/noun-lines");
        String next = "국내 대형 유통 업체 물류 현장 근무 경력자";
        aiClient.reply(requirements(item, next));

        assertThat(reading(postingId, "지원 자격:\n" + item + "\n" + next).organize(postingId))
                .isEqualTo(Outcome.DONE);
    }

    @Test
    @DisplayName("글머리표로 나눈 항목은 조사처럼 끝나도 따로 본다")
    void keepsMarkedItemsThatEndLikeParticles() {
        Long postingId = fixture.crawled("https://example.com/jobs/marked-lines");
        String body = "지원 자격:\n- 제조업 원가 관리와 결산 평가\n- 부서별 예산 편성과 집행 협의\n- 정부 지원 사업 정산과 보고";
        aiClient.reply(requirements("제조업 원가 관리와 결산 평가", "부서별 예산 편성과 집행 협의", "정부 지원 사업 정산과 보고"));

        assertThat(reading(postingId, body).organize(postingId)).isEqualTo(Outcome.DONE);
    }

    @Test
    @DisplayName("수집한 공고라도 긴 줄을 그대로 옮긴 답은 버린다")
    void rejectsCopiedLongCollectedLines() {
        Long postingId = fixture.crawled("https://example.com/jobs/long-lines");
        String body = "지원 자격:\n전국 지점의 비품 구매 계획을 세우고 협력 업체와 단가를\n조정하며 분기마다 재고를 점검하고 결과를 보고해 본";
        aiClient.reply(requirements("전국 지점의 비품 구매 계획을 세우고 협력 업체와 단가를", "조정하며 분기마다 재고를 점검하고 결과를 보고해 본"));

        assertThat(reading(postingId, body).organize(postingId)).isEqualTo(Outcome.FAILED);

        assertThat(fixture.requirements(postingId)).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "사무 보조를 모집합니다.\n경력 3년 이상 / 학력 무관 / 운전면허 소지자 / 컴퓨터활용능력 우대 / 인근 거주자 우대 / 즉시 출근 가능자",
                "사무 보조를 모집합니다.\n- 경력 3년 이상\n- 학력 무관\n• 운전면허 소지자\n1. 컴퓨터활용능력 우대\n2) 인근 거주자 우대\n즉시 출근 가능자"
            })
    @DisplayName("짧은 항목을 나열한 공고는 항목을 그대로 답해도 저장한다")
    void keepsShortListedItems(String body) {
        Long postingId = fixture.imported(userId, URL, body);
        aiClient.reply(requirements("경력 3년 이상", "학력 무관", "운전면허 소지자", "컴퓨터활용능력 우대", "인근 거주자 우대", "즉시 출근 가능자"));

        assertThat(organize(postingId)).isEqualTo(Outcome.DONE);

        assertThat(fixture.requirements(postingId)).hasSize(6);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                // 목록 속 긴 문장을 쪼개 옮김
                "사내 총무 업무를 삼 년 이상 맡아|비품과 자산을 직접 관리해 본 경험이|있는 분",
                // 쉼표로 이어진 긴 문장을 쉼표에서 쪼개 옮김
                "전국 지점의 비품 구매 계획을 세우고|협력 업체와 단가를 조정하며|분기마다 재고를 점검하는 일"
            })
    @DisplayName("목록이 있는 공고라도 긴 문장을 쪼개 옮긴 답은 버린다")
    void rejectsSplitSentenceInList(String contents) {
        String body = "- 학력 무관\n- 사내 총무 업무를 삼 년 이상 맡아 비품과 자산을 직접 관리해 본 경험이 있는 분\n"
                + "- 전국 지점의 비품 구매 계획을 세우고, 협력 업체와 단가를 조정하며, 분기마다 재고를 점검하는 일";
        Long postingId = fixture.imported(userId, URL, body);
        aiClient.reply(requirements(contents.split("\\|")));

        assertThat(organize(postingId)).isEqualTo(Outcome.FAILED);

        assertThat(fixture.requirements(postingId)).isEmpty();
    }

    private void hash(Long postingId, String hash) {
        jdbcTemplate.update(
                "update job_postings set content_hash = ? where id = ?",
                "null".equals(hash) ? null : hash.repeat(64),
                postingId);
    }

    private String jobCategory(Long postingId) {
        return jdbcTemplate.queryForObject(
                "select job_category from job_postings where id = ?", String.class, postingId);
    }
}
