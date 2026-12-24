package com.back.domain.posting.crawl;

import com.back.domain.application.repository.ApplicationRepository;
import com.back.domain.notification.event.NotificationEvent;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;

/**
 * 바뀐 공고를 담은 회원에게 알린다. 공고 저장이 끝난 뒤 트랜잭션 밖에서 불러야 알림마다 따로 저장돼, 한 건의 실패가 공고 저장과 다른 알림을 취소하지
 * 않는다. 실패한 알림은 다시 보내지 않는다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class PostingChangeNotifier {

    private final ApplicationRepository applicationRepository;
    private final ApplicationEventPublisher eventPublisher;

    /** 예외를 밖으로 내보내지 않는다. 로그에는 오류 종류만 남긴다. */
    public void notifyHolders(long postingId) {
        try {
            applicationRepository.findHolders(postingId).forEach(holder -> publish(postingId, holder));
        } catch (RuntimeException e) {
            log.warn(
                    "공고 바뀜 알림 실패 postingId={} error={}", postingId, e.getClass().getName());
        }
    }

    private void publish(long postingId, ApplicationRepository.Holder holder) {
        try {
            eventPublisher.publishEvent(new NotificationEvent.PostingChanged(
                    holder.getUserId(), holder.getApplicationId(), holder.getCompanyName(), holder.getPostingTitle()));
        } catch (RuntimeException e) {
            log.warn(
                    "공고 바뀜 알림 실패 postingId={} error={}", postingId, e.getClass().getName());
        }
    }
}
