package com.back.domain.posting.crawl;

import com.back.domain.posting.repository.JobPostingRepository;
import java.time.Clock;
import java.time.LocalDate;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 더 지원할 수 없는 공고를 닫는다. */
@Slf4j
@Service
@RequiredArgsConstructor
public class PostingCloser {

    private final JobPostingRepository jobPostingRepository;
    private final Clock clock;

    /** 마감일이 오늘(한국 시간)보다 앞인 공고를 닫는다. 마감일 당일은 열어 둔다. */
    @Transactional
    public void closeExpired() {
        int closed = jobPostingRepository.closeExpired(LocalDate.now(clock));
        log.info("마감일 지난 공고 닫음 count={}", closed);
    }
}
