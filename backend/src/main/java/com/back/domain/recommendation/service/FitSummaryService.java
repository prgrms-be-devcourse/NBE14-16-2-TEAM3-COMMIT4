package com.back.domain.recommendation.service;

import com.back.domain.career.repository.CareerProfileRepository;
import com.back.domain.posting.dto.PostingSummaryResponse.Recommendation;
import com.back.domain.posting.entity.JobPosting;
import com.back.domain.posting.entity.PostingRequirement;
import com.back.domain.posting.entity.RequirementKind;
import com.back.domain.posting.repository.JobPostingRepository;
import com.back.domain.posting.repository.PostingRequirementRepository;
import com.back.domain.recommendation.RecommendationProperties;
import com.back.domain.recommendation.dto.FitSummaryResponse;
import com.back.domain.recommendation.dto.FitSummaryResponse.Item;
import com.back.domain.recommendation.dto.FitSummaryResponse.Preferred;
import com.back.domain.recommendation.dto.FitSummaryResponse.PreferredItem;
import com.back.domain.recommendation.dto.FitSummaryResponse.Required;
import com.back.domain.recommendation.dto.FitSummaryResponse.Tag;
import com.back.domain.recommendation.dto.FitSummaryResponse.Talent;
import com.back.domain.recommendation.dto.FitSummaryResponse.UncountedItem;
import com.back.domain.recommendation.entity.RecommendationMatch;
import com.back.domain.recommendation.entity.RecommendationScore;
import com.back.domain.recommendation.entity.RecommendationScoreId;
import com.back.domain.recommendation.event.RecommendationStale;
import com.back.domain.recommendation.repository.RecommendationMatchRepository;
import com.back.domain.recommendation.repository.RecommendationScoreRepository;
import com.back.domain.recommendation.service.RecommendationService.Judgement;
import com.back.domain.recommendation.service.ScoreCalculator.Match;
import com.back.domain.reference.entity.TalentTag;
import com.back.global.exception.BusinessException;
import com.back.global.exception.ErrorCode;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 맞춤 요약 (API 명세 4-1). AI 를 부르지 않고 저장된 추천 결과로 만든다. */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class FitSummaryService {

    private final JobPostingRepository jobPostingRepository;
    private final CareerProfileRepository careerProfileRepository;
    private final PostingRequirementRepository requirementRepository;
    private final RecommendationScoreRepository scoreRepository;
    private final RecommendationMatchRepository matchRepository;
    private final RecommendationService recommendationService;
    private final RecommendationProperties properties;
    private final ApplicationEventPublisher events;

    /** 저장된 점수가 없거나 지금 정보와 어긋나면 계산을 시작하고 빈 값을 준다. */
    public Optional<FitSummaryResponse> get(Long userId, Long postingId) {
        JobPosting posting = jobPostingRepository
                .findVisibleWithCompany(postingId, userId)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND));
        // 추천 표시와 같은 기준: 직무, 연차, 기술을 다 채운 회원에게만 보여 준다
        if (!careerProfileRepository.isFilled(userId)) {
            throw new BusinessException(ErrorCode.CAREER_PROFILE_REQUIRED);
        }
        Judgement judgement = recommendationService.judge(userId, posting);
        return switch (judgement.status()) {
            case CAREER_PROFILE_REQUIRED -> throw new BusinessException(ErrorCode.CAREER_PROFILE_REQUIRED);
            case BASE_RESUME_REQUIRED -> throw new BusinessException(ErrorCode.BASE_RESUME_REQUIRED);
            case REQUIREMENTS_NOT_READY ->
                throw new BusinessException(ErrorCode.REQUIREMENTS_NOT_READY, "이 공고는 요건이 정리되지 않았어요.");
            case REQUIREMENTS_FAILED -> throw new BusinessException(ErrorCode.REQUIREMENTS_FAILED);
            // 다시 계산해도 점수가 생기지 않으므로 기다리게 하지 않는다
            case NOT_ENOUGH_REQUIREMENTS -> Optional.of(summarize(posting, judgement, null));
            case SCORED -> {
                RecommendationScore stored = scoreRepository
                        .findById(new RecommendationScoreId(userId, postingId))
                        .orElse(null);
                if (stored == null || !isCurrent(stored, judgement)) {
                    events.publishEvent(new RecommendationStale.Pair(userId, postingId));
                    yield Optional.empty();
                }
                yield Optional.of(summarize(posting, judgement, stored));
            }
        };
    }

    /** 저장된 결과가 지금 정보로 낸 판정과 같은지. 같을 때만 보여 주므로 저장된 matched 와 checks 가 어긋나지 않는다. */
    private boolean isCurrent(RecommendationScore stored, Judgement judgement) {
        if (stored.getTotalScore() == null
                || stored.getTotalScore().compareTo(judgement.score().total()) != 0
                || stored.isRecommended() != judgement.recommended()) {
            return false;
        }
        List<RecommendationMatch> matches = matchRepository.findByUserIdAndPostingId(
                stored.getUserId(), stored.getPosting().getId());
        return matches.size() == judgement.matches().size()
                && matches.stream().allMatch(saved -> {
                    Match now = judgement.matches().get(saved.getRequirement().getId());
                    return now != null
                            && saved.isMatched() == now.matched()
                            && saved.getFoundInDocType() == now.foundIn();
                });
    }

    /** stored 는 점수가 없으면 null 이다. */
    private FitSummaryResponse summarize(JobPosting posting, Judgement judgement, RecommendationScore stored) {
        List<Item> required = new ArrayList<>();
        List<UncountedItem> uncounted = new ArrayList<>();
        List<PreferredItem> preferred = new ArrayList<>();
        Map<Long, Tag> tags = new LinkedHashMap<>();
        for (PostingRequirement requirement : requirementRepository.findAllOfPosting(posting)) {
            Long id = requirement.getId();
            Match match = judgement.matches().get(id);
            if (match == null) {
                if (requirement.getKind() == RequirementKind.REQUIRED) {
                    uncounted.add(new UncountedItem(id, requirement.getContent()));
                }
            } else if (requirement.getKind() == RequirementKind.REQUIRED) {
                required.add(new Item(id, requirement.getContent(), match.matched(), match.foundIn(), match.checks()));
            } else if (match.matched() && requirement.getKind() == RequirementKind.PREFERRED) {
                preferred.add(new PreferredItem(id, requirement.getContent(), match.foundIn()));
            } else if (match.matched()) {
                // 여러 줄이 같은 꼬리표일 수 있다
                TalentTag tag = requirement.getTalentTag();
                tags.putIfAbsent(tag.getId(), new Tag(tag.getId(), tag.getName(), match.foundIn()));
            }
        }
        long matchedCount = required.stream().filter(Item::matched).count();
        Required requiredPart = new Required(matchedCount, required.size(), required, uncounted);
        Preferred preferredPart = new Preferred(preferred);
        Talent talentPart = new Talent(List.copyOf(tags.values()));
        if (stored == null) {
            return new FitSummaryResponse(
                    false, "비교할 수 있는 필수 요건이 적어서 추천할지 정하지 못했어요.", null, requiredPart, preferredPart, talentPart, null);
        }
        // 공고 상세의 추천 표시와 같은 값이 나오게 같은 코드로 만든다
        boolean recommendable = posting.isRecommendable(LocalDate.now(ZoneId.systemDefault()));
        Recommendation recommendation = Recommendation.from(stored, recommendable, properties.recommendScore());
        String reason = "필수 요건 %d개 중 %d개가 맞아요.".formatted(required.size(), matchedCount);
        if (matchedCount == required.size() && !recommendation.isRecommended()) {
            reason += exclusion(judgement.mismatches(), !recommendable);
        }
        return new FitSummaryResponse(
                recommendation.isRecommended(),
                reason,
                recommendation.fitLevel(),
                requiredPart,
                preferredPart,
                talentPart,
                stored.getCalculatedAt().atZone(ZoneId.systemDefault()).toOffsetDateTime());
    }

    /** 필수 요건이 다 맞는데도 추천에서 빠진 까닭. 원문이 내려간 공고도 마감으로 다룬다. 점수가 모자란 것뿐이면 빈 글이다. */
    private static String exclusion(List<String> mismatches, boolean closed) {
        String conditions = "희망 조건(" + String.join(", ", mismatches) + ")과 달라요.";
        if (closed) {
            return mismatches.isEmpty() ? " 다만 마감한 공고예요." : " 다만 마감한 공고이고 " + conditions;
        }
        return mismatches.isEmpty() ? "" : " 다만 " + conditions;
    }
}
