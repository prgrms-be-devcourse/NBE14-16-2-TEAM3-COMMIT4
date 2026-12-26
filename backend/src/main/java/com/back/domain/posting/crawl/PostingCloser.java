package com.back.domain.posting.crawl;

import com.back.domain.posting.entity.JobPosting;
import com.back.domain.posting.entity.PostingStatus;
import com.back.domain.posting.repository.JobPostingRepository;
import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.ConcurrencyFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 더 지원할 수 없는 공고를 닫는다. */
@Slf4j
@Service
@RequiredArgsConstructor
public class PostingCloser {

    private final JobPostingRepository jobPostingRepository;
    private final CrawlMetrics metrics;
    private final Clock clock;

    /**
     * 주소가 앞부분으로 시작하는 수집 공고 가운데 이번에 안 보인 것에 원문이 내려간 시각을 적고, 열려 있으면 닫는다. 저장한 내용은
     * 남긴다. 목록을 끝까지 읽었을 때만 부른다.
     *
     * @param seen 이번 목록에 있던 정리된 원문 링크
     * @return 새로 닫은 수
     */
    @Transactional
    public int closeMissing(String urlPrefix, Set<String> seen) {
        // DB 가 주소의 대소문자를 구분하지 않으므로 여기서도 같게 본다.
        Set<String> found = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        found.addAll(seen);
        List<JobPosting> missing =
                jobPostingRepository
                        .findByOwnerUserIdIsNullAndSourceRemovedAtIsNullAndSourceUrlStartingWith(urlPrefix)
                        .stream()
                        .filter(posting -> !found.contains(posting.getSourceUrl()))
                        .toList();
        List<Long> open = idsOf(missing, PostingStatus.OPEN);
        List<Long> closed = idsOf(missing, PostingStatus.CLOSED);
        LocalDateTime now = LocalDateTime.now(clock);
        if (!closed.isEmpty()) {
            jobPostingRepository.markRemoved(closed, now);
        }
        return open.isEmpty() ? 0 : jobPostingRepository.closeRemoved(open, now);
    }

    private static List<Long> idsOf(List<JobPosting> postings, PostingStatus status) {
        return postings.stream()
                .filter(posting -> posting.getStatus() == status)
                .map(JobPosting::getId)
                .toList();
    }

    /** 마감일이 오늘(한국 시간)보다 앞인 공고를 닫는다. 마감일 당일은 열어 둔다. */
    public void closeExpired() {
        LocalDate today = LocalDate.now(clock);
        int closed;
        try {
            closed = jobPostingRepository.closeExpired(today);
        } catch (ConcurrencyFailureException e) {
            // 회원의 추천 계산과 겹치면 교착이 날 수 있다. 하루 한 번뿐인 일이라 새 트랜잭션에서 한 번 더 한다
            closed = jobPostingRepository.closeExpired(today);
        }
        metrics.expired(closed);
        log.info("마감일 지난 공고 닫음 count={}", closed);
    }
}
