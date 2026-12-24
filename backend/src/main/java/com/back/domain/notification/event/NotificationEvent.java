package com.back.domain.notification.event;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.Objects;

/**
 * 다른 도메인이 "이 회원에게 알릴 일이 생겼다"고 알려 주는 이벤트. 값만 담는다. 문구를 만들고 저장하는 일은 알림 도메인이 한다.
 *
 * <pre>{@code
 * private final ApplicationEventPublisher eventPublisher;
 *
 * eventPublisher.publishEvent(new NotificationEvent.PostingChanged(userId, applicationId, "토스", "백엔드 개발자"));
 * }</pre>
 *
 * <ul>
 *   <li>내보낸 쪽과 같은 스레드, 같은 트랜잭션에서 바로 저장한다. 롤백되면 알림도 함께 취소된다. 트랜잭션 밖이면 알림만 따로 저장한다.
 *   <li>저장에 실패하면 내보낸 쪽으로 예외가 가고, 그 트랜잭션은 예외를 잡아도 롤백된다. 여러 명에게 보내는 작업은 알림마다 트랜잭션을 나눠야 한 건의 실패가
 *       나머지를 취소하지 않는다.
 *   <li>웹 알림을 끈 회원의 알림과, 추천 알림을 끈 회원의 추천 알림은 저장하지 않는다. 내보내는 쪽은 확인하지 않아도 된다.
 *   <li>보낼 시점(며칠 전), 공고별 마감 알림 종, 지원 상태는 확인하지 않는다. 내보내는 쪽이 거른다.
 *   <li>같은 이벤트를 두 번 내보내면 두 번 저장한다. 중복은 내보내는 쪽이 막는다.
 * </ul>
 */
public sealed interface NotificationEvent {

    long userId();

    /**
     * 일정이 다가왔다.
     *
     * @param startTime 시작 시간을 넣지 않은 일정이면 null
     * @param daysBefore 며칠 전 알림인지. 당일이면 0
     */
    record ScheduleUpcoming(
            long userId,
            long applicationId,
            String scheduleTitle,
            LocalDate scheduleDate,
            LocalTime startTime,
            int daysBefore)
            implements NotificationEvent {

        public ScheduleUpcoming {
            Objects.requireNonNull(scheduleTitle, "scheduleTitle");
            Objects.requireNonNull(scheduleDate, "scheduleDate");
            requireNotNegative(daysBefore);
        }
    }

    /**
     * 담은 공고의 마감이 다가왔다.
     *
     * @param daysBefore 며칠 전 알림인지. 당일이면 0
     */
    record DeadlineUpcoming(
            long userId,
            long applicationId,
            String companyName,
            String postingTitle,
            LocalDate deadline,
            int daysBefore)
            implements NotificationEvent {

        public DeadlineUpcoming {
            Objects.requireNonNull(companyName, "companyName");
            Objects.requireNonNull(postingTitle, "postingTitle");
            Objects.requireNonNull(deadline, "deadline");
            requireNotNegative(daysBefore);
        }
    }

    /**
     * 새 추천 공고가 생겼다. 한 회원의 새 추천 공고를 모두 묶어 한 번만 내보낸다.
     *
     * @param postingCount 새 추천 공고 수. "새 추천 공고 N개"의 N 이다
     * @param companyNames 그 공고들의 회사 이름. 같은 이름이 여러 번 있어도 한 번만 적는다
     */
    record PostingsRecommended(long userId, int postingCount, List<String> companyNames) implements NotificationEvent {

        public PostingsRecommended {
            companyNames = List.copyOf(companyNames);
            if (companyNames.isEmpty()) {
                throw new IllegalArgumentException("회사 이름이 하나 이상 있어야 합니다.");
            }
            if (postingCount < companyNames.stream().distinct().count()) {
                throw new IllegalArgumentException("새 추천 공고 수는 회사 수보다 적을 수 없습니다.");
            }
        }
    }

    /** 담은 공고의 내용이 바뀌었다. 그 공고를 담은 회원마다 하나씩 내보낸다. */
    record PostingChanged(long userId, long applicationId, String companyName, String postingTitle)
            implements NotificationEvent {

        public PostingChanged {
            Objects.requireNonNull(companyName, "companyName");
            Objects.requireNonNull(postingTitle, "postingTitle");
        }
    }

    private static void requireNotNegative(int daysBefore) {
        if (daysBefore < 0) {
            throw new IllegalArgumentException("daysBefore 는 0 이상이어야 합니다.");
        }
    }
}
