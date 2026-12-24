package com.back.domain.posting.crawl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import com.back.domain.application.entity.Application;
import com.back.domain.application.entity.ApplicationStatus;
import com.back.domain.application.repository.ApplicationRepository;
import com.back.domain.notification.entity.Notification;
import com.back.domain.notification.entity.NotificationSetting;
import com.back.domain.notification.entity.NotificationType;
import com.back.domain.notification.repository.NotificationRepository;
import com.back.domain.notification.repository.NotificationSettingRepository;
import com.back.domain.posting.entity.JobPosting;
import com.back.domain.posting.entity.PostingStatus;
import com.back.domain.posting.repository.JobPostingRepository;
import com.back.domain.reference.entity.JobCategory;
import com.back.domain.reference.entity.Region;
import com.back.domain.reference.repository.RegionRepository;
import com.back.support.IntegrationTest;
import com.back.support.PostingFixture;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import jakarta.persistence.EntityManager;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.support.TransactionTemplate;

/** 수집을 두 번 돌려 담은 회원의 알림을 본다. 트랜잭션이 나뉘는 것을 봐야 해서 테스트에 @Transactional 을 붙이지 않는다. */
@IntegrationTest
@ExtendWith(OutputCaptureExtension.class)
class PostingChangedNotificationTest {

    @Autowired
    private PostingSaver saver;

    @Autowired
    private PostingCloser closer;

    @Autowired
    private PostingChangeNotifier notifier;

    @Autowired
    private JobPostingRepository jobPostingRepository;

    @Autowired
    private RegionRepository regionRepository;

    @MockitoSpyBean
    private ApplicationRepository applicationRepository;

    @MockitoSpyBean
    private NotificationRepository notificationRepository;

    @Autowired
    private NotificationSettingRepository settingRepository;

    @Autowired
    private TransactionTemplate transactionTemplate;

    @Autowired
    private EntityManager em;

    @Autowired
    private JdbcTemplate jdbc;

    private final FakeSite site = new FakeSite();
    private final String key = UUID.randomUUID().toString().substring(0, 8);
    private final String path = "/" + key;
    private final String url = FakeSiteCollector.LIST + path;
    private final String company = "알림상사" + key;
    private final String regionA = "가" + key;
    private final String regionB = "나" + key;
    private final String laterRegion = "다" + key;
    private final List<Long> userIds = new ArrayList<>();

    private record Facts(String title, String region, String experience, String deadline) {}

    private Facts before;

    @BeforeEach
    void setUp() {
        regionRepository.save(new Region(regionA));
        regionRepository.save(new Region(regionB));
        before = new Facts("회계 담당자", regionA, "경력 3년 이상", "2027-01-31");
    }

    @AfterEach
    void tearDown() {
        userIds.forEach(id -> jdbc.update("delete from users where id = ?", id));
        jdbc.update("delete from job_postings where source_url like ?", url + "%");
        jdbc.update("delete from companies where name = ?", company);
        jdbc.update("delete from regions where name in (?, ?, ?)", regionA, regionB, laterRegion);
    }

    private void page(Facts facts) {
        site.html(FakeSiteCollector.LIST, "<a class='posting' href='/careers" + path + "'>보기</a>");
        site.html(url, """
                <span class='company'>%s</span><h1>%s</h1><span class='region'>%s</span>
                <span class='experience'>%s</span><span class='deadline'>%s</span>
                """.formatted(company, facts.title(), facts.region(), facts.experience(), facts.deadline()));
    }

    private Facts retitled() {
        return new Facts("재무 담당자", before.region(), before.experience(), before.deadline());
    }

    /** 목록에서 내 공고가 빠지고 다른 공고 하나만 보인다. */
    private void removedFromList() {
        site.html(FakeSiteCollector.LIST, "<a class='posting' href='/careers" + path + "-other'>보기</a>");
        site.html(url + "-other", "<span class='company'>" + company + "</span><h1>다른 공고</h1>");
    }

    private void crawl() {
        CrawlProperties properties = new CrawlProperties(
                "",
                "team@jobs.example",
                Map.of("fake-site", new CrawlProperties.Collector(true)),
                List.of(),
                List.of());
        new CrawlRunner(
                        List.of(new FakeSiteCollector()),
                        properties,
                        site,
                        new RequestThrottle(() -> 0L, duration -> {}),
                        saver,
                        closer,
                        notifier,
                        new CrawlMetrics(new SimpleMeterRegistry()))
                .run("all");
    }

    private JobPosting saved() {
        return jobPostingRepository.findByOwnerUserIdIsNullAndSourceUrl(url).orElseThrow();
    }

    /** 공고를 담은 회원 하나를 만든다. 돌려주는 값은 지원 id 다. */
    private long holder() {
        long userId = PostingFixture.insertUser(jdbc, UUID.randomUUID() + "@example.com");
        userIds.add(userId);
        settingRepository.save(NotificationSetting.initial(userId, true));
        long postingId = saved().getId();
        return transactionTemplate.execute(tx -> {
            Application application = new Application(userId, em.getReference(JobPosting.class, postingId));
            em.persist(application);
            return application.getId();
        });
    }

    private List<Notification> notifications(int holder) {
        return notificationRepository.findAll().stream()
                .filter(notification -> notification.getUserId().equals(userIds.get(holder)))
                .toList();
    }

    @Test
    @DisplayName("바뀌면 담은 회원마다 하나씩 보내고, 같은 내용을 다시 모으면 더 보내지 않는다")
    void onePerHolderOnce() {
        page(before);
        crawl();
        long first = holder();
        long second = holder();

        page(retitled());
        crawl();
        crawl();

        assertThat(notifications(0)).singleElement().satisfies(notification -> {
            assertThat(notification.getType()).isEqualTo(NotificationType.POSTING_CHANGED);
            assertThat(notification.getApplicationId()).isEqualTo(first);
        });
        assertThat(notifications(1)).extracting(Notification::getApplicationId).containsExactly(second);
        // 회원이 몇 명이든 담은 회원은 한 번에 읽는다.
        verify(applicationRepository, times(1)).findHolders(anyLong());
    }

    @Test
    @DisplayName("최종 합격과 불합격한 지원만 빼고 보낸다")
    void skipsFinishedApplications() {
        page(before);
        crawl();
        ApplicationStatus[] statuses = ApplicationStatus.values();
        for (ApplicationStatus status : statuses) {
            jdbc.update("update applications set status = ? where id = ?", status.name(), holder());
        }

        page(retitled());
        crawl();

        for (int i = 0; i < statuses.length; i++) {
            boolean finished =
                    statuses[i] == ApplicationStatus.FINAL_PASSED || statuses[i] == ApplicationStatus.REJECTED;
            assertThat(notifications(i)).as(statuses[i].name()).hasSize(finished ? 0 : 1);
        }
    }

    @ParameterizedTest(name = "{0}")
    @CsvSource({
        "지역, B, 경력 3년 이상, 2027-01-31",
        "지역이 표에 없는 곳으로, NONE, 경력 3년 이상, 2027-01-31",
        "경력, A, 경력 5년 이상, 2027-01-31",
        "마감일, A, 경력 3년 이상, 2027-02-28"
    })
    @DisplayName("지역, 경력, 마감일이 바뀌어도 보낸다")
    void eachFact(String what, String region, String experience, String deadline) {
        page(before);
        crawl();
        holder();

        String newRegion = switch (region) {
            case "A" -> regionA;
            case "B" -> regionB;
            default -> "표에없는곳";
        };
        page(new Facts(before.title(), newRegion, experience, deadline));
        crawl();

        assertThat(notifications(0)).hasSize(1);
    }

    @Test
    @DisplayName("그대로이거나, 마감되거나, 되살아나기만 하면 보내지 않는다")
    void noChangeCloseReopen() {
        page(before);
        crawl();
        holder();

        crawl();
        removedFromList();
        crawl();
        assertThat(saved().getStatus()).isEqualTo(PostingStatus.CLOSED);
        page(before);
        crawl();

        assertThat(saved().getStatus()).isEqualTo(PostingStatus.OPEN);
        assertThat(notifications(0)).isEmpty();
    }

    @Test
    @DisplayName("처음 저장과 직무만 바뀐 것은 알릴 바뀜이 아니다")
    void createdOrCategoryOnly() {
        CollectedPosting posting =
                new CollectedPosting(company, before.title(), regionA, before.experience(), null, url);
        assertThat(saver.save(posting).changedPostingId()).isNull();

        PostingSaver.Saved saved = saver.save(new CollectedPosting(
                company, before.title(), regionA, before.experience(), null, url, JobCategory.BACKEND));

        assertThat(saved.result()).isEqualTo(PostingSaver.Result.UPDATED);
        assertThat(saved.changedPostingId()).isNull();
    }

    @Test
    @DisplayName("지역 표가 늘어 빈 지역이 채워지기만 한 것은 보내지 않는다")
    void regionTableGrew() {
        page(new Facts(before.title(), laterRegion, before.experience(), before.deadline()));
        crawl();
        holder();

        regionRepository.save(new Region(laterRegion));
        crawl();

        assertThat(jdbc.queryForObject(
                        "select region_id is not null from job_postings where source_url = ?", Boolean.class, url))
                .isTrue();
        assertThat(notifications(0)).isEmpty();
    }

    @ParameterizedTest(name = "{0}")
    @CsvSource({"경력만 채워짐, 회계 담당자, '', 경력 3년 이상, 0", "제목도 바뀜, 재무 담당자, '', 경력 3년 이상, 1", "경력이 빠짐, 회계 담당자, 경력 3년 이상, '', 1"
    })
    @DisplayName("비어 있던 경력이 채워지기만 한 것은 보내지 않는다")
    void experienceFilled(String what, String title, String first, String second, int sent) {
        page(new Facts(before.title(), before.region(), first, before.deadline()));
        crawl();
        holder();

        page(new Facts(title, before.region(), second, before.deadline()));
        crawl();

        assertThat(saved().getExperience()).isEqualTo(second.isEmpty() ? null : second);
        assertThat(notifications(0)).hasSize(sent);
    }

    @Test
    @DisplayName("한 사람의 알림이 실패해도 공고 변경과 다른 사람의 알림은 저장된다")
    void oneFailureKeepsTheRest(CapturedOutput output) {
        page(before);
        crawl();
        holder();
        holder();
        long failing = userIds.getFirst();
        doThrow(new IllegalStateException("실패메시지"))
                .when(notificationRepository)
                .save(argThat(notification -> notification != null && notification.getUserId() == failing));

        page(retitled());
        crawl();

        assertThat(saved().getTitle()).isEqualTo("재무 담당자");
        assertThat(notifications(0)).isEmpty();
        assertThat(notifications(1)).hasSize(1);
        assertThat(output).contains("알림 실패").doesNotContain("실패메시지");
    }
}
