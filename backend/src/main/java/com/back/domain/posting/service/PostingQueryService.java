package com.back.domain.posting.service;

import com.back.domain.career.repository.CareerProfileRepository;
import com.back.domain.posting.dto.PostingCursor;
import com.back.domain.posting.dto.PostingDetailResponse;
import com.back.domain.posting.dto.PostingListResponse;
import com.back.domain.posting.dto.PostingSearchRequest;
import com.back.domain.posting.dto.PostingSummaryResponse;
import com.back.domain.posting.dto.PostingSummaryResponse.MyApplication;
import com.back.domain.posting.dto.PostingSummaryResponse.Recommendation;
import com.back.domain.posting.dto.PostingView;
import com.back.domain.posting.entity.JobPosting;
import com.back.domain.posting.entity.PostingRequirement;
import com.back.domain.posting.repository.JobPostingRepository;
import com.back.domain.posting.repository.PostingQueryRepository;
import com.back.domain.posting.repository.PostingRequirementRepository;
import com.back.domain.posting.repository.PostingRequirementSkillRepository;
import com.back.domain.recommendation.RecommendationProperties;
import com.back.domain.recommendation.repository.RecommendationScoreRepository;
import com.back.domain.reference.dto.ReferenceResponse;
import com.back.global.exception.BusinessException;
import com.back.global.exception.ErrorCode;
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
    private final CareerProfileRepository careerProfileRepository;
    private final RecommendationScoreRepository recommendationScoreRepository;
    private final RecommendationProperties recommendationProperties;
    private final JobPostingRepository jobPostingRepository;
    private final PostingRequirementRepository postingRequirementRepository;
    private final PostingRequirementSkillRepository postingRequirementSkillRepository;

    /** userId 는 로그인하지 않았으면 null 이다. */
    public PostingListResponse getList(Long userId, PostingSearchRequest request) {
        // 보안 설정은 view 파라미터만 본다. 다른 이름(!view)으로 들어온 값도 여기서 막는다.
        if (userId == null && request.view() != PostingView.ALL) {
            throw new BusinessException(ErrorCode.LOGIN_REQUIRED);
        }
        PostingCursor cursor = request.cursor() == null ? null : PostingCursor.parse(request.cursor());
        boolean filled = isFilled(userId);
        if (request.view() == PostingView.RECOMMENDED && !filled) {
            throw new BusinessException(ErrorCode.CAREER_PROFILE_REQUIRED);
        }
        int size = request.size();
        LocalDate today = LocalDate.now(ZoneId.systemDefault());

        List<JobPosting> found = postingQueryRepository.findPage(userId, request, today, cursor, size + 1);
        boolean hasNext = found.size() > size;
        List<JobPosting> page = hasNext ? found.subList(0, size) : found;

        return new PostingListResponse(
                summarize(userId, page, filled),
                hasNext ? PostingCursor.after(page.getLast(), today) : null,
                hasNext,
                postingQueryRepository.count(userId, request, today));
    }

    /** userId 는 로그인하지 않았으면 null 이다. */
    public List<PostingSummaryResponse> summarize(Long userId, List<JobPosting> postings) {
        return summarize(userId, postings, isFilled(userId));
    }

    private boolean isFilled(Long userId) {
        return userId != null && careerProfileRepository.isFilled(userId);
    }

    private List<PostingSummaryResponse> summarize(Long userId, List<JobPosting> postings, boolean filled) {
        LocalDateTime now = LocalDateTime.now(ZoneId.systemDefault());
        Map<Long, List<ReferenceResponse>> skills = skillsOf(postings);
        Map<Long, MyApplication> applications = applicationsOf(userId, postings);
        Map<Long, Recommendation> recommendations = recommendationsOf(userId, postings, filled);
        return postings.stream()
                .map(posting -> PostingSummaryResponse.of(
                        posting,
                        skills.getOrDefault(posting.getId(), List.of()),
                        applications.get(posting.getId()),
                        recommendations.get(posting.getId()),
                        now))
                .toList();
    }

    public PostingDetailResponse getDetail(Long userId, Long postingId) {
        JobPosting posting = jobPostingRepository
                .findVisibleWithCompany(postingId, userId)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND));
        PostingSummaryResponse summary = summarize(userId, List.of(posting)).getFirst();
        if (posting.isTakenDown()) {
            return PostingDetailResponse.takenDown(summary);
        }
        List<PostingRequirement> requirements = postingRequirementRepository.findAllOfPosting(posting);
        return PostingDetailResponse.of(posting, summary, requirements, skillsOfRequirements(requirements));
    }

    /** 요건 id 별 기술. */
    private Map<Long, List<ReferenceResponse>> skillsOfRequirements(List<PostingRequirement> requirements) {
        return postingRequirementSkillRepository.findAllOfRequirements(requirements).stream()
                .collect(Collectors.groupingBy(
                        link -> link.getRequirement().getId(),
                        Collectors.mapping(
                                link -> new ReferenceResponse(
                                        link.getSkill().getId(), link.getSkill().getName()),
                                Collectors.toList())));
    }

    private Map<Long, MyApplication> applicationsOf(Long userId, List<JobPosting> postings) {
        if (userId == null) {
            return Map.of();
        }
        return postingQueryRepository.findApplications(userId, postings).stream()
                .collect(
                        Collectors.toMap(application -> application.getPosting().getId(), MyApplication::from));
    }

    private Map<Long, Recommendation> recommendationsOf(Long userId, List<JobPosting> postings, boolean filled) {
        // 직무, 연차, 기술을 다 채운 회원에게만 보여 준다. 비우기 전에 계산한 점수가 남아 있을 수 있다
        if (!filled) {
            return Map.of();
        }
        return recommendationScoreRepository.findByUserIdAndPostingInAndTotalScoreIsNotNull(userId, postings).stream()
                .collect(Collectors.toMap(
                        score -> score.getPosting().getId(),
                        score -> Recommendation.from(
                                score,
                                score.getPosting().isRecommendable(LocalDate.now(ZoneId.systemDefault())),
                                recommendationProperties.recommendScore())));
    }

    private Map<Long, List<ReferenceResponse>> skillsOf(List<JobPosting> postings) {
        return postingQueryRepository.findSkills(postings).stream()
                .collect(Collectors.groupingBy(
                        link -> link.getPosting().getId(),
                        Collectors.mapping(
                                link -> new ReferenceResponse(
                                        link.getSkill().getId(), link.getSkill().getName()),
                                Collectors.toList())));
    }
}
