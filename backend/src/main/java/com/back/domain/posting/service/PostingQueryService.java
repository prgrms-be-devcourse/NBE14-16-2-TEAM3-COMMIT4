package com.back.domain.posting.service;

import com.back.domain.posting.dto.PostingCursor;
import com.back.domain.posting.dto.PostingListResponse;
import com.back.domain.posting.dto.PostingSearchRequest;
import com.back.domain.posting.dto.PostingSummaryResponse;
import com.back.domain.posting.entity.JobPosting;
import com.back.domain.posting.repository.PostingQueryRepository;
import com.back.domain.reference.dto.ReferenceResponse;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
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
        PostingCursor cursor = request.cursor() == null ? null : PostingCursor.parse(request.cursor());
        int size = request.size();
        LocalDateTime now = LocalDateTime.now(ZoneId.systemDefault());
        LocalDate today = now.toLocalDate();

        List<JobPosting> found = postingQueryRepository.findPage(userId, request, today, cursor, size + 1);
        boolean hasNext = found.size() > size;
        List<JobPosting> page = hasNext ? found.subList(0, size) : found;

        Map<Long, List<ReferenceResponse>> skills = skillsOf(page);
        return new PostingListResponse(
                page.stream()
                        .map(posting -> PostingSummaryResponse.of(
                                posting, skills.getOrDefault(posting.getId(), List.of()), now))
                        .toList(),
                hasNext ? PostingCursor.after(page.getLast()) : null,
                hasNext,
                postingQueryRepository.count(userId, request, today));
    }

    private Map<Long, List<ReferenceResponse>> skillsOf(List<JobPosting> postings) {
        return postingQueryRepository.findSkills(postings).stream()
                .collect(Collectors.groupingBy(
                        link -> link.getPosting().getId(),
                        Collectors.mapping(link -> ReferenceResponse.from(link.getSkill()), Collectors.toList())));
    }
}
