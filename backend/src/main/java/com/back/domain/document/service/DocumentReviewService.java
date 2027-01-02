package com.back.domain.document.service;

import com.back.domain.career.dto.CareerProfileSaveRequest.SkillScore;
import com.back.domain.career.entity.CareerProfileSkill;
import com.back.domain.career.service.CareerProfileService;
import com.back.domain.document.dto.DocumentReviewResponse;
import com.back.domain.document.dto.DocumentReviewResponse.AiResultVersion;
import com.back.domain.document.dto.ManualReviewRequest;
import com.back.domain.document.dto.ReviewConfirmRequest;
import com.back.domain.document.dto.ReviewConfirmResponse;
import com.back.domain.document.dto.ReviewUpdateRequest;
import com.back.domain.document.dto.ReviewUpdateRequest.ExperienceItem;
import com.back.domain.document.entity.BaseDocument;
import com.back.domain.document.entity.DocType;
import com.back.domain.document.entity.Document;
import com.back.domain.document.entity.DocumentVersion;
import com.back.domain.document.entity.ItemOrigin;
import com.back.domain.document.entity.NormalizedDocument;
import com.back.domain.document.entity.NormalizedDocumentExperience;
import com.back.domain.document.entity.NormalizedDocumentJobCategory;
import com.back.domain.document.entity.NormalizedDocumentRegion;
import com.back.domain.document.entity.NormalizedDocumentSkill;
import com.back.domain.document.entity.NormalizedDocumentTalentTag;
import com.back.domain.document.entity.ReviewMethod;
import com.back.domain.document.entity.ReviewStatus;
import com.back.domain.document.repository.BaseDocumentRepository;
import com.back.domain.document.repository.DocumentVersionRepository;
import com.back.domain.document.repository.NormalizedDocumentRepository;
import com.back.domain.document.repository.StoredFileRepository;
import com.back.domain.recommendation.event.RecommendationStale;
import com.back.domain.reference.entity.Education;
import com.back.domain.reference.entity.JobCategory;
import com.back.domain.reference.entity.TalentTag;
import com.back.domain.reference.repository.TalentTagRepository;
import com.back.global.exception.BusinessException;
import com.back.global.exception.ErrorCode;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/** 문서 검토 결과를 직접 쓰고, 보고, 고치고, 확인해 저장한다 (명세 3-12, 3-13, 3-14, 3-16). */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class DocumentReviewService {

    private final NormalizedDocumentRepository normalizedDocumentRepository;
    private final DocumentVersionRepository documentVersionRepository;
    private final BaseDocumentRepository baseDocumentRepository;
    private final StoredFileRepository storedFileRepository;
    private final TalentTagRepository talentTagRepository;
    private final CareerProfileService careerProfileService;
    private final ReviewStatusReader reviewStatusReader;
    private final Clock clock;
    private final ApplicationEventPublisher eventPublisher;

    public DocumentReviewResponse get(Long userId, Long versionId) {
        // 상태를 결과보다 먼저 읽는다 (find 설명 참고)
        ReviewStatus status = reviewStatusReader.find(List.of(versionId)).get(versionId);
        DocumentVersion version = findVersion(userId, versionId);
        NormalizedDocument review =
                normalizedDocumentRepository.findByDocumentVersionId(versionId).orElse(null);
        if (review != null) {
            return toResponse(review, status == null ? ReviewStatus.DONE : status);
        }
        if (status == null) {
            throw new BusinessException(ErrorCode.REVIEW_NOT_FOUND);
        }
        return DocumentReviewResponse.withoutResult(version, status, isBase(version));
    }

    /** 사용자가 직접 쓴 결과를 저장한다. 글자를 뽑지 못한 파일도 된다. */
    @Transactional
    public DocumentReviewResponse write(Long userId, Long versionId, ManualReviewRequest request) {
        // 회원을 잠근 뒤에 결과가 있는지 본다. 동시에 보내도 늦은 쪽은 DB 오류가 아니라 409 를 받는다
        lockUser(userId);
        DocumentVersion version = findVersion(userId, versionId);
        if (version.getDocument().getDocType() == DocType.ETC) {
            throw new BusinessException(ErrorCode.DOC_TYPE_NOT_REVIEWABLE);
        }
        normalizedDocumentRepository.findByDocumentVersionId(versionId).ifPresent(review -> {
            throw new BusinessException(ErrorCode.REVIEW_ALREADY_EXISTS, Map.of("reviewId", review.getId()));
        });

        // DB 는 마이크로초까지만 담는다. 미리 잘라야 응답과 저장된 값이 같다
        NormalizedDocument review = new NormalizedDocument(
                version, ReviewMethod.MANUAL, LocalDateTime.now(clock).truncatedTo(ChronoUnit.MICROS));
        replaceItems(
                review,
                request.careerYears(),
                request.education(),
                request.jobCategories(),
                request.regionIds(),
                request.skills(),
                request.talentTagIds());
        request.experiences().forEach(content -> review.addExperience(content, ItemOrigin.USER));
        return toResponse(normalizedDocumentRepository.save(review), ReviewStatus.DONE);
    }

    /**
     * 결과 전체를 바꾼다. 그대로 둔 항목은 origin 을 지키고, 더하거나 바꾼 항목은 USER 가 된다.
     *
     * <p>READ_COMMITTED 인 까닭은 {@link CareerProfileService#save} 와 같다. 목록을 지우고 새로 넣을 때 다른 회원의 줄과의 빈틈까지
     * 잠그면 교착 상태가 된다.
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public DocumentReviewResponse update(Long userId, Long reviewId, ReviewUpdateRequest request) {
        lockUser(userId);
        NormalizedDocument review = findReview(userId, reviewId);
        edit(review, request);
        normalizedDocumentRepository.flush(); // 새 경험의 id 가 응답에 들어가야 한다
        Long versionId = review.getDocumentVersion().getId();
        DocumentReviewResponse response = toResponse(
                review, reviewStatusReader.find(List.of(versionId)).getOrDefault(versionId, ReviewStatus.DONE));
        if (response.isBase()) {
            eventPublisher.publishEvent(new RecommendationStale.User(userId));
        }
        return response;
    }

    /**
     * 사용자가 확인한 결과를 저장한다. 결과 고치기, 베이스 정하기, 커리어 프로필 저장이 한 트랜잭션이라 하나라도 실패하면 모두 그대로다.
     *
     * <p>READ_COMMITTED 인 까닭은 {@link #update} 와 같다. 안에서 부르는 {@link CareerProfileService#save} 도 이 설정을 따른다.
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public ReviewConfirmResponse confirm(Long userId, Long reviewId, ReviewConfirmRequest request) {
        lockUser(userId);
        NormalizedDocument review = findReview(userId, reviewId);
        DocumentVersion version = review.getDocumentVersion();
        DocType docType = version.getDocument().getDocType();
        boolean saveProfile = request.careerProfile() != null;
        if (saveProfile && docType != DocType.RESUME) {
            throw new BusinessException(ErrorCode.NOT_A_RESUME);
        }

        boolean edited = request.review() != null;
        if (edited) {
            edit(review, request.review());
        }
        Optional<Long> currentBase = baseDocumentRepository.findVersionId(userId, docType);
        boolean wasBase = currentBase.filter(version.getId()::equals).isPresent();
        boolean becomesBase = !wasBase && (request.registerAsBase() || currentBase.isEmpty());
        if (becomesBase) {
            baseDocumentRepository.save(new BaseDocument(userId, docType, version));
        }
        // 추천을 다시 계산하라는 알림은 한 번만 보낸다. 프로필을 저장하면 save 가 보낸다
        if (saveProfile) {
            careerProfileService.save(userId, request.careerProfile());
        } else if (becomesBase || (wasBase && edited)) {
            eventPublisher.publishEvent(new RecommendationStale.User(userId));
        }
        return new ReviewConfirmResponse(reviewId, version.getId(), docType, wasBase || becomesBase, saveProfile);
    }

    private NormalizedDocument findReview(Long userId, Long reviewId) {
        return normalizedDocumentRepository
                .findMine(reviewId, userId)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND));
    }

    /** 결과 전체를 요청대로 바꾼다. */
    private void edit(NormalizedDocument review, ReviewUpdateRequest request) {
        Map<Long, String> kept = findKeptExperiences(review, request.experiences());

        replaceItems(
                review,
                request.careerYears(),
                request.education(),
                request.jobCategories(),
                request.regionIds(),
                request.skills(),
                request.talentTagIds());
        review.editExperiences(kept);
        request.experiences().stream()
                .filter(item -> item.id() == null)
                .forEach(item -> review.addExperience(item.content(), ItemOrigin.USER));
    }

    private void lockUser(Long userId) {
        // 잠금이 트랜잭션의 첫 조회여야 한다 (lockUser 설명 참고)
        if (storedFileRepository.lockUser(userId).isEmpty()) {
            throw new BusinessException(ErrorCode.LOGIN_REQUIRED); // 로그인한 뒤 탈퇴한 사용자
        }
    }

    private DocumentVersion findVersion(Long userId, Long versionId) {
        return documentVersionRepository
                .findByIdAndDocumentUserId(versionId, userId)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND));
    }

    /** 경험을 뺀 항목을 요청대로 바꾼다. 방금 만든 결과는 지금 항목이 없어서 모두 USER 가 된다. */
    private void replaceItems(
            NormalizedDocument review,
            BigDecimal careerYears,
            Education education,
            List<JobCategory> jobCategories,
            List<Long> regionIds,
            List<SkillScore> skills,
            List<Long> talentTagIds) {
        Map<JobCategory, ItemOrigin> jobCategoryOrigins = review.getJobCategories().stream()
                .collect(Collectors.toMap(
                        NormalizedDocumentJobCategory::getJobCategory, NormalizedDocumentJobCategory::getOrigin));
        Map<Long, ItemOrigin> regionOrigins = review.getRegions().stream()
                .collect(Collectors.toMap(item -> item.getRegion().getId(), NormalizedDocumentRegion::getOrigin));
        Map<Long, NormalizedDocumentSkill> currentSkills = review.getSkills().stream()
                .collect(Collectors.toMap(item -> item.getSkill().getId(), Function.identity()));
        Map<Long, ItemOrigin> talentTagOrigins = review.getTalentTags().stream()
                .collect(Collectors.toMap(item -> item.getTalentTag().getId(), NormalizedDocumentTalentTag::getOrigin));

        review.replace(
                careerYears == null ? null : careerYears.intValueExact(), // 소수는 요청 검사가 이미 막았다
                education,
                jobCategories.stream()
                        .distinct()
                        .map(value -> new NormalizedDocumentJobCategory(
                                value, jobCategoryOrigins.getOrDefault(value, ItemOrigin.USER)))
                        .toList(),
                careerProfileService.findRegions(regionIds).stream()
                        .map(region -> new NormalizedDocumentRegion(
                                region, regionOrigins.getOrDefault(region.getId(), ItemOrigin.USER)))
                        .toList(),
                careerProfileService.findSkills(skills).stream()
                        .map(item -> toReviewSkill(
                                item, currentSkills.get(item.getSkill().getId())))
                        .toList(),
                findTalentTags(talentTagIds).stream()
                        .map(tag -> new NormalizedDocumentTalentTag(
                                tag, talentTagOrigins.getOrDefault(tag.getId(), ItemOrigin.USER)))
                        .toList());
    }

    /** 점수만 바꿔도 사용자가 고친 것이다. */
    private static NormalizedDocumentSkill toReviewSkill(CareerProfileSkill next, NormalizedDocumentSkill current) {
        boolean same = current != null && Objects.equals(current.getScore(), next.getScore());
        return new NormalizedDocumentSkill(
                next.getSkill(), next.getScore(), same ? current.getOrigin() : ItemOrigin.USER);
    }

    private List<TalentTag> findTalentTags(List<Long> talentTagIds) {
        Set<Long> ids = new HashSet<>(talentTagIds);
        List<TalentTag> tags = talentTagRepository.findAllById(ids);
        if (tags.size() != ids.size()) {
            tags.forEach(tag -> ids.remove(tag.getId()));
            throw new BusinessException(ErrorCode.INVALID_INPUT, "목록에 없는 인재상 꼬리표가 있어요.", Map.of("talentTagIds", ids));
        }
        return tags;
    }

    /** 요청에서 id 가 있는 경험. 이 결과에 없는 id 나 두 번 나온 id 는 거절한다. */
    private static Map<Long, String> findKeptExperiences(NormalizedDocument review, List<ExperienceItem> items) {
        Set<Long> currentIds = review.getExperiences().stream()
                .map(NormalizedDocumentExperience::getId)
                .collect(Collectors.toSet());
        Map<Long, String> kept = new HashMap<>();
        for (ExperienceItem item : items) {
            if (item.id() == null) {
                continue;
            }
            if (!currentIds.contains(item.id()) || kept.put(item.id(), item.content()) != null) {
                throw new BusinessException(
                        ErrorCode.INVALID_INPUT, "고칠 수 없는 경험이 있어요.", Map.of("experienceId", item.id()));
            }
        }
        return kept;
    }

    private DocumentReviewResponse toResponse(NormalizedDocument review, ReviewStatus status) {
        DocumentVersion version = review.getDocumentVersion();
        AiResultVersion aiResultVersion = review.getMethod() == ReviewMethod.AI
                ? null
                : normalizedDocumentRepository
                        .findAiVersionOfSameFile(version.getId())
                        .map(found -> new AiResultVersion(found.getId(), found.getVersionNo()))
                        .orElse(null);
        return DocumentReviewResponse.of(review, status, isBase(version), aiResultVersion);
    }

    private boolean isBase(DocumentVersion version) {
        Document document = version.getDocument();
        return baseDocumentRepository
                .findVersionId(document.getUserId(), document.getDocType())
                .filter(version.getId()::equals)
                .isPresent();
    }
}
