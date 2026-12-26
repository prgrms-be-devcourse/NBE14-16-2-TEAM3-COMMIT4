package com.back.domain.posting.requirement;

import com.back.domain.posting.entity.JobPosting;
import com.back.domain.posting.entity.PostingRequirement;
import com.back.domain.posting.entity.PostingRequirementSkill;
import com.back.domain.posting.entity.RequirementStatus;
import com.back.domain.posting.entity.SourceType;
import com.back.domain.posting.repository.JobPostingRepository;
import com.back.domain.posting.repository.PostingRequirementRepository;
import com.back.domain.posting.repository.PostingRequirementSkillRepository;
import com.back.domain.recommendation.event.RecommendationStale;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;

/** 다른 사람이 같은 주소, 같은 내용의 공고를 가져와 이미 정리했으면 요건, 연차, 직무만 복사한다. 회사, 제목, 본문은 옮기지 않는다. */
@Component
@RequiredArgsConstructor
public class RequirementCopier {

    private static final Pattern ORIGIN = Pattern.compile("[A-Za-z][A-Za-z0-9+.-]*://[^/?#]*");

    private final JobPostingRepository jobPostingRepository;
    private final PostingRequirementRepository requirementRepository;
    private final PostingRequirementSkillRepository requirementSkillRepository;
    private final ApplicationEventPublisher events;

    public Optional<JobPosting> findSource(String sourceUrl, String contentHash) {
        // 해시가 없으면 내용이 같은지 알 수 없어 새로 정리한다.
        if (contentHash == null) {
            return Optional.empty();
        }
        // DB 는 주소의 대소문자를 구분하지 않아 후보를 받아 다시 고른다.
        return jobPostingRepository
                .findBySourceTypeAndSourceUrlAndRequirementStatusOrderById(
                        SourceType.USER, sourceUrl, RequirementStatus.DONE)
                .stream()
                .filter(candidate -> sameAddress(candidate.getSourceUrl(), sourceUrl)
                        && contentHash.equals(candidate.getContentHash()))
                .findFirst();
    }

    /** 부르는 쪽의 트랜잭션 안에서 부른다. */
    public void copy(JobPosting source, JobPosting target) {
        for (PostingRequirement from : requirementRepository.findByPostingIdOrderBySortOrderAscIdAsc(source.getId())) {
            PostingRequirement requirement = requirementRepository.save(new PostingRequirement(
                    target,
                    from.getKind(),
                    from.getContent(),
                    from.getTalentTag(),
                    from.getMatchMode(),
                    from.getMinCareerYears(),
                    from.getMinEducation(),
                    from.getSortOrder()));
            requirementSkillRepository
                    .findByRequirementId(from.getId())
                    .forEach(skill -> requirementSkillRepository.save(
                            new PostingRequirementSkill(requirement, skill.getSkill(), skill.getMinScore())));
        }
        target.requirementsOrganized(source.getMinCareerYears(), source.getMaxCareerYears(), source.getJobCategory());
        events.publishEvent(new RecommendationStale.Posting(target.getId()));
    }

    // 스킴과 호스트만 대소문자를 구분하지 않는다. 경로와 쿼리는 글자 그대로 같아야 한다.
    private static boolean sameAddress(String one, String other) {
        return lowerHost(one).equals(lowerHost(other));
    }

    private static String lowerHost(String url) {
        Matcher origin = ORIGIN.matcher(url);
        return origin.lookingAt() ? origin.group().toLowerCase(Locale.ROOT) + url.substring(origin.end()) : url;
    }
}
