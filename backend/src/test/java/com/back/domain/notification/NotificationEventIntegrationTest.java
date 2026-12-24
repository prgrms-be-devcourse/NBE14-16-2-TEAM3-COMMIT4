package com.back.domain.notification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.back.domain.application.entity.Application;
import com.back.domain.notification.entity.Notification;
import com.back.domain.notification.entity.NotificationSetting;
import com.back.domain.notification.entity.NotificationType;
import com.back.domain.notification.event.NotificationEvent;
import com.back.domain.notification.event.NotificationEvent.DeadlineUpcoming;
import com.back.domain.notification.event.NotificationEvent.PostingChanged;
import com.back.domain.notification.event.NotificationEvent.PostingsRecommended;
import com.back.domain.notification.event.NotificationEvent.ScheduleUpcoming;
import com.back.domain.notification.repository.NotificationRepository;
import com.back.domain.notification.repository.NotificationSettingRepository;
import com.back.domain.notification.repository.NotificationTimingRepository;
import com.back.domain.posting.entity.JobPosting;
import com.back.domain.user.entity.User;
import com.back.domain.user.repository.UserRepository;
import com.back.global.security.DevAccount;
import com.back.support.IntegrationTest;
import com.back.support.PostingFixture;
import jakarta.persistence.EntityManager;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/** 다른 도메인처럼 이벤트를 내보내고 알림이 저장되는지 본다. 커밋과 롤백을 직접 봐야 해서 테스트에 @Transactional 을 붙이지 않는다. */
@IntegrationTest
@ExtendWith(OutputCaptureExtension.class)
class NotificationEventIntegrationTest {

    @Autowired
    private ApplicationEventPublisher eventPublisher;

    @Autowired
    private NotificationRepository notificationRepository;

    @Autowired
    private NotificationSettingRepository settingRepository;

    @Autowired
    private NotificationTimingRepository timingRepository;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private TransactionTemplate transactionTemplate;

    @Autowired
    private EntityManager em;

    @Autowired
    private JdbcTemplate jdbc;

    private long userId;
    private long applicationId;
    private JobPosting posting;

    @BeforeEach
    void setUp() {
        userId = PostingFixture.insertUser(jdbc, UUID.randomUUID() + "@example.com");
        settingRepository.save(NotificationSetting.initial(userId, true));
        transactionTemplate.executeWithoutResult(tx -> {
            posting = PostingFixture.posting(em, "https://example.com/jobs/" + UUID.randomUUID());
            Application application = new Application(userId, posting);
            em.persist(application);
            applicationId = application.getId();
        });
    }

    @AfterEach
    void tearDown() {
        jdbc.update("delete from users where id = ?", userId);
        jdbc.update("delete from job_postings where id = ?", posting.getId());
        jdbc.update("delete from companies where id = ?", posting.getCompany().getId());
    }

    @Test
    @DisplayName("일정 알림은 일정 제목과 날짜, 시간을 담고 안 읽은 채로 저장된다")
    void schedule() {
        publishInTransaction(new ScheduleUpcoming(
                userId, applicationId, "핀노트 코딩 테스트", LocalDate.of(2026, 12, 22), LocalTime.of(14, 0), 1));

        Notification saved = onlyOne();
        assertThat(saved.getType()).isEqualTo(NotificationType.SCHEDULE);
        assertThat(saved.getTitle()).isEqualTo("핀노트 코딩 테스트");
        assertThat(saved.getBody()).isEqualTo("12월 22일 (화) 14:00 · 1일 전");
        assertThat(saved.getApplicationId()).isEqualTo(applicationId);
        assertThat(saved.getRecommendCount()).isNull();
        assertThat(saved.getReadAt()).isNull();
        assertThat(saved.getCreatedAt()).isNotNull();
    }

    @Test
    @DisplayName("시작 시간이 없는 당일 일정은 시간을 빼고 '오늘'로 적는다")
    void scheduleWithoutTimeToday() {
        publishInTransaction(
                new ScheduleUpcoming(userId, applicationId, "핀노트 면접", LocalDate.of(2026, 12, 22), null, 0));

        assertThat(onlyOne().getBody()).isEqualTo("12월 22일 (화) · 오늘");
    }

    @Test
    @DisplayName("마감 알림은 회사와 남은 날, 공고 제목과 마감일을 담는다")
    void deadline() {
        publishInTransaction(
                new DeadlineUpcoming(userId, applicationId, "모아페이", "백엔드 개발자", LocalDate.of(2026, 12, 24), 3));

        Notification saved = onlyOne();
        assertThat(saved.getType()).isEqualTo(NotificationType.DEADLINE);
        assertThat(saved.getTitle()).isEqualTo("모아페이 공고 마감 3일 전");
        assertThat(saved.getBody()).isEqualTo("백엔드 개발자 · 12월 24일 (목)");
        assertThat(saved.getApplicationId()).isEqualTo(applicationId);
    }

    @Test
    @DisplayName("추천 알림은 여러 공고를 하나로 묶고, 회사는 세 곳까지만 적는다")
    void recommend() {
        publishInTransaction(new PostingsRecommended(userId, 4, List.of("트립온", "채움소프트", "새벽마켓", "모아페이")));

        Notification saved = onlyOne();
        assertThat(saved.getType()).isEqualTo(NotificationType.RECOMMEND);
        assertThat(saved.getTitle()).isEqualTo("새 추천 공고 4개");
        assertThat(saved.getBody()).isEqualTo("트립온, 채움소프트, 새벽마켓 외");
        assertThat(saved.getRecommendCount()).isEqualTo(4);
        assertThat(saved.getApplicationId()).isNull();
    }

    @Test
    @DisplayName("추천 알림에서 같은 회사는 한 번만 적고, 개수는 받은 공고 수를 쓴다. 못 적은 회사가 없으면 '외'를 붙이지 않는다")
    void recommendSameCompany() {
        publishInTransaction(new PostingsRecommended(userId, 5, List.of("트립온", "트립온", "채움소프트", "새벽마켓")));

        Notification saved = onlyOne();
        assertThat(saved.getTitle()).isEqualTo("새 추천 공고 5개");
        assertThat(saved.getRecommendCount()).isEqualTo(5);
        assertThat(saved.getBody()).isEqualTo("트립온, 채움소프트, 새벽마켓");
    }

    @Test
    @DisplayName("같은 회사를 한 번만 적어도 세 곳이 넘으면 '외'를 붙인다")
    void recommendSameCompanyWithMore() {
        publishInTransaction(new PostingsRecommended(userId, 5, List.of("트립온", "트립온", "채움소프트", "새벽마켓", "모아페이")));

        assertThat(onlyOne().getBody()).isEqualTo("트립온, 채움소프트, 새벽마켓 외");
    }

    @Test
    @DisplayName("공고 바뀜 알림은 회사와 공고 제목을 담는다")
    void postingChanged() {
        publishInTransaction(postingChangedEvent());

        Notification saved = onlyOne();
        assertThat(saved.getType()).isEqualTo(NotificationType.POSTING_CHANGED);
        assertThat(saved.getTitle()).isEqualTo("담은 공고의 내용이 바뀌었어요");
        assertThat(saved.getBody()).isEqualTo("모아페이 · 백엔드 개발자");
        assertThat(saved.getApplicationId()).isEqualTo(applicationId);
    }

    @Test
    @DisplayName("내보낸 쪽의 트랜잭션에서 바로 저장하고, 롤백되면 알림도 함께 취소된다")
    void rollback() {
        transactionTemplate.executeWithoutResult(tx -> {
            eventPublisher.publishEvent(postingChangedEvent());
            assertThat(countInDb()).isEqualTo(1);
            tx.setRollbackOnly();
        });

        assertThat(countInDb()).isZero();
    }

    @Test
    @DisplayName("트랜잭션 밖에서 내보내도 저장한다")
    void withoutTransaction() {
        eventPublisher.publishEvent(postingChangedEvent());

        assertThat(countInDb()).isEqualTo(1);
    }

    @Test
    @DisplayName("웹 알림을 끈 회원의 알림은 저장하지 않는다")
    void webDisabled() {
        jdbc.update("update notification_settings set web_enabled = false where user_id = ?", userId);

        publishInTransaction(postingChangedEvent());
        publishInTransaction(new PostingsRecommended(userId, 1, List.of("트립온")));

        assertThat(countInDb()).isZero();
    }

    @Test
    @DisplayName("알림 설정이 없는 회원이면 저장하지 않고 경고를 남긴다. 내보낸 쪽은 실패하지 않는다")
    void withoutSetting(CapturedOutput output) {
        jdbc.update("delete from notification_settings where user_id = ?", userId);

        publishInTransaction(postingChangedEvent());

        assertThat(countInDb()).isZero();
        assertThat(output).contains("알림 설정이 없는 회원", "type=PostingChanged, userId=" + userId);
    }

    @Test
    @DisplayName("추천 알림만 끈 회원은 추천 알림만 받지 않는다")
    void recommendDisabled() {
        jdbc.update("update notification_settings set recommend_enabled = false where user_id = ?", userId);

        publishInTransaction(new PostingsRecommended(userId, 1, List.of("트립온")));
        assertThat(countInDb()).isZero();

        publishInTransaction(postingChangedEvent());
        assertThat(countInDb()).isEqualTo(1);
    }

    @Test
    @DisplayName("저장에 실패하면 내보낸 쪽이 같은 트랜잭션에서 남긴 기록도 함께 취소되고, 다시 보낼 수 있다")
    void failureRollsBackPublisher() {
        PostingChanged deleted = new PostingChanged(userId, Long.MAX_VALUE, "모아페이", "백엔드 개발자");

        assertThatThrownBy(() -> transactionTemplate.executeWithoutResult(tx -> {
                    jdbc.update("update users set nickname = '보낸기록' where id = ?", userId);
                    eventPublisher.publishEvent(deleted);
                }))
                .isInstanceOf(DataIntegrityViolationException.class);

        assertThat(jdbc.queryForObject("select nickname from users where id = ?", String.class, userId))
                .isNotEqualTo("보낸기록");
        assertThat(countInDb()).isZero();

        publishInTransaction(postingChangedEvent());
        assertThat(countInDb()).isEqualTo(1);
    }

    @Test
    @DisplayName("회사 이름과 공고 제목이 가장 길어도 칸을 넘지 않고 그대로 저장된다")
    void longestNames() {
        String company = "가".repeat(100);
        String title = "나".repeat(200);

        publishInTransaction(
                new DeadlineUpcoming(userId, applicationId, company, title, LocalDate.of(2026, 12, 24), 7));
        Notification deadline = onlyOne();
        assertThat(deadline.getTitle()).isEqualTo(company + " 공고 마감 7일 전");
        assertThat(deadline.getBody()).isEqualTo(title + " · 12월 24일 (목)");

        jdbc.update("delete from notifications where user_id = ?", userId);
        publishInTransaction(new PostingChanged(userId, applicationId, company, title));
        assertThat(onlyOne().getBody()).isEqualTo(company + " · " + title);
    }

    @Test
    @DisplayName("새 추천 공고 수가 회사 수보다 적으면 이벤트를 만들 수 없다")
    void recommendCountTooSmall() {
        assertThatThrownBy(() -> new PostingsRecommended(userId, 1, List.of("트립온", "채움소프트")))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("알림 설정 없이 만들어 둔 개발용 계정도 앱을 켜면 설정이 생긴다. 다시 켜도 그대로다")
    void devAccountGetsSettings() {
        transactionTemplate.executeWithoutResult(tx -> {
            tx.setRollbackOnly();
            long devId = userRepository
                    .findByEmail(DevAccount.EMAIL)
                    .orElseGet(() -> userRepository.save(User.social(DevAccount.EMAIL, DevAccount.NICKNAME)))
                    .getId();
            DevAccount devAccount = new DevAccount(userRepository, settingRepository, timingRepository);

            devAccount.run(null);
            devAccount.run(null);

            assertThat(settingRepository.findById(devId)).get().matches(NotificationSetting::isWebEnabled);
            assertThat(timingRepository.findByUserId(devId)).hasSize(2);
        });
    }

    private PostingChanged postingChangedEvent() {
        return new PostingChanged(userId, applicationId, "모아페이", "백엔드 개발자");
    }

    private void publishInTransaction(NotificationEvent event) {
        transactionTemplate.executeWithoutResult(tx -> eventPublisher.publishEvent(event));
    }

    private Notification onlyOne() {
        List<Notification> mine = notificationRepository.findAll().stream()
                .filter(notification -> notification.getUserId() == userId)
                .toList();
        assertThat(mine).hasSize(1);
        return mine.getFirst();
    }

    private int countInDb() {
        return jdbc.queryForObject("select count(*) from notifications where user_id = ?", Integer.class, userId);
    }
}
