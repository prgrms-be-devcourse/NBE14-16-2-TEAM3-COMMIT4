package com.back.domain.posting.service;

import com.back.domain.posting.dto.PostingCursor;
import com.back.domain.posting.dto.PostingListResponse;
import com.back.domain.posting.dto.PostingSearchRequest;
import com.back.domain.posting.dto.PostingSummaryResponse;
import com.back.domain.posting.entity.JobPosting;
import com.back.domain.posting.repository.PostingQueryRepository;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class PostingQueryService {

    private final PostingQueryRepository postingQueryRepository;

    /** userId 는 로그인하지 않았으면 null 이다. */
    public PostingListResponse getList(Long userId, PostingSearchRequest request) {
        String query = request.query() == null || request.query().isBlank()
                ? null
                : request.query().strip();
        PostingCursor cursor = request.cursor() == null ? null : PostingCursor.parse(request.cursor());
        int size = request.size();

        List<JobPosting> found = postingQueryRepository.findPage(userId, query, cursor, size + 1);
        boolean hasNext = found.size() > size;
        List<JobPosting> page = hasNext ? found.subList(0, size) : found;

        LocalDateTime now = LocalDateTime.now(ZoneId.systemDefault());
        return new PostingListResponse(
                page.stream()
                        .map(posting -> PostingSummaryResponse.of(posting, now))
                        .toList(),
                hasNext ? PostingCursor.after(page.getLast()) : null,
                hasNext,
                postingQueryRepository.count(userId, query));
    }
}
