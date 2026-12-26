package com.back.domain.recommendation.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.doThrow;

import com.back.domain.notification.event.NotificationEvent.PostingsRecommended;
import com.back.domain.notification.service.NotificationService;
import com.back.support.IntegrationTest;
import com.back.support.RecommendationFixture;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.context.event.ApplicationEvents;
import org.springframework.test.context.event.RecordApplicationEvents;

/** 아침 알림이 회원에게 어떤 이벤트를 내보내는지 확인한다. */
@IntegrationTest
@RecordApplicationEvents
class RecommendationNoticeJobTest {

    @Autowired
    private RecommendationNoticeJob job;

    @Autowired
    private RecommendationService service;

    @Autowired
    private StringRedisTemplate redis;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private ApplicationEvents events;

    @Autowired
    private MeterRegistry meters;

    @MockitoSpyBean
    private NotificationService notifications;

    private RecommendationFixture fixture;
    private long userId;

    @BeforeEach
    void setUp() {
        fixture = new RecommendationFixture(jdbc);
        userId = member();
        newDay();
    }

    @AfterEach
    void cleanUp() {
        fixture.cleanUp();
    }

    /** 직무, 연차, 기술을 다 채우고 베이스 이력서가 있는 회원. */
    private long member() {
        long id = fixture.user();
        fixture.profile(id, 3, "Java");
        jdbc.update("insert into career_profile_job_categories (user_id, job_category) values (?, 'BACKEND')", id);
        fixture.base(id, "RESUME");
        return id;
    }

    private void newDay() {
        redis.delete(redis.keys("recommendation:notice:*"));
    }

    private long posting(String company) {
        long posting = fixture.posting();
        fixture.requirement(posting, "REQUIRED", "Java");
        fixture.requirement(posting, "REQUIRED", "Java");
        jdbc.update(
                "update companies c join job_postings j on j.company_id = c.id set c.name = ? where j.id = ?",
                company,
                posting);
        return posting;
    }

    private List<PostingsRecommended> sent(long user) {
        return events.stream(PostingsRecommended.class)
                .filter(event -> event.userId() == user)
                .toList();
    }

    @Test
    @DisplayName("새 추천 공고가 여러 개여도 회원마다 이벤트는 하나고, 같은 회사의 공고 2건은 수 2 다")
    void oneEventPerUser() {
        posting("가나");
        posting("가나");
        posting("다라");

        job.run();

        assertThat(sent(userId)).hasSize(1);
        assertThat(sent(userId).getFirst().postingCount()).isEqualTo(3);
        assertThat(sent(userId).getFirst().companyNames()).containsExactlyInAnyOrder("가나", "다라");
    }

    @Test
    @DisplayName("마감했거나 마감일이 지났거나 원문이 내려갔거나 직접 가져온 공고는 알리지 않는다")
    void excludesPostings() {
        long closed = posting("마감");
        long expired = posting("기한지남");
        long removed = posting("원문없음");
        long imported = fixture.posting(userId);
        fixture.requirement(imported, "REQUIRED", "Java");
        fixture.requirement(imported, "REQUIRED", "Java");
        posting("접수중");
        // 점수 줄이 이미 있는 채로 바뀐 경우를 본다
        service.calculateForUser(userId);
        jdbc.update("update job_postings set status = 'CLOSED' where id = ?", closed);
        jdbc.update("update job_postings set deadline = '2000-01-01' where id = ?", expired);
        jdbc.update("update job_postings set source_removed_at = current_timestamp(6) where id = ?", removed);

        job.run();

        assertThat(sent(userId)).hasSize(1);
        assertThat(sent(userId).getFirst().postingCount()).isEqualTo(1);
        assertThat(sent(userId).getFirst().companyNames()).containsExactly("접수중");
    }

    @Test
    @DisplayName("직무, 연차, 기술을 다 채우지 않은 회원에게는 보내지 않는다")
    void onlyFilledProfile() {
        jdbc.update("delete from career_profile_job_categories where user_id = ?", userId);
        posting("가나");

        job.run();

        assertThat(sent(userId)).isEmpty();
    }

    @Test
    @DisplayName("같은 날에는 한 번만 보내고, 다음 날에도 같은 공고는 점수 줄을 다시 만들어도 다시 알리지 않는다")
    void neverTwice() {
        long first = posting("가나");
        job.run();
        posting("다라");
        job.run();
        assertThat(sent(userId)).hasSize(1);

        // 다음 날: 그사이 올라온 것만 알린다
        newDay();
        service.calculateForUser(userId);
        job.run();
        assertThat(sent(userId)).hasSize(2);
        assertThat(sent(userId).getLast().companyNames()).containsExactly("다라");
        assertThat(fixture.scores(userId, first)).noneMatch(row -> row.endsWith("-"));

        // 새 추천 공고가 없으면 보내지 않는다
        newDay();
        job.run();
        assertThat(sent(userId)).hasSize(2);
    }

    @Test
    @DisplayName("한 회원에게 보내지 못해도 다른 회원은 받고, 못 보낸 회원의 기록은 남지 않는다")
    void oneFailureDoesNotStopOthers() {
        long other = member();
        long posting = posting("가나");
        doThrow(new IllegalStateException("boom"))
                .when(notifications)
                .save(argThat(event -> event != null && event.userId() == userId));
        double sentBefore = count("recommendation.notice.users", "result", "sent");
        double failedBefore = count("recommendation.notice.users", "result", "failed");
        double postingsBefore = count("recommendation.notice.postings");

        job.run();

        assertThat(sent(other)).hasSize(1);
        assertThat(fixture.scores(userId, posting)).containsExactly("100.00|1|-");
        assertThat(count("recommendation.notice.users", "result", "sent") - sentBefore)
                .isPositive();
        assertThat(count("recommendation.notice.users", "result", "failed") - failedBefore)
                .isEqualTo(1);
        assertThat(count("recommendation.notice.postings") - postingsBefore).isPositive();
    }

    private double count(String name, String... tags) {
        Counter counter = meters.find(name).tags(tags).counter();
        return counter == null ? 0 : counter.count();
    }
}
