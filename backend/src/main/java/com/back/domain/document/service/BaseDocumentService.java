package com.back.domain.document.service;

import com.back.domain.document.dto.BaseDocumentResponse;
import com.back.domain.document.entity.BaseDocument;
import com.back.domain.document.entity.DocType;
import com.back.domain.document.entity.DocumentVersion;
import com.back.domain.document.entity.ReviewStatus;
import com.back.domain.document.repository.BaseDocumentInfo;
import com.back.domain.document.repository.BaseDocumentRepository;
import com.back.domain.document.repository.DocumentVersionRepository;
import com.back.domain.document.repository.StoredFileRepository;
import com.back.domain.recommendation.event.RecommendationStale;
import com.back.global.exception.BusinessException;
import com.back.global.exception.ErrorCode;
import java.time.ZoneOffset;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/** 베이스 문서 보기와 정하기 (명세 3-11, 3-15). */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class BaseDocumentService {

    private final BaseDocumentRepository baseDocumentRepository;
    private final DocumentVersionRepository documentVersionRepository;
    private final StoredFileRepository storedFileRepository;
    private final ReviewStatusReader reviewStatusReader;
    private final ApplicationEventPublisher eventPublisher;

    /**
     * 세 종류를 항상 준다. 베이스가 없는 종류는 null 이다.
     *
     * <p>READ_COMMITTED 인 까닭은 {@link ReviewStatusReader#find} 설명에 있다.
     */
    @Transactional(readOnly = true, isolation = Isolation.READ_COMMITTED)
    public Map<DocType, BaseDocumentResponse> getAll(Long userId) {
        Map<DocType, BaseDocumentResponse> bases = new EnumMap<>(DocType.class);
        bases.put(DocType.RESUME, null);
        bases.put(DocType.PORTFOLIO, null);
        bases.put(DocType.COVER_LETTER, null);
        List<BaseDocumentInfo> infos = baseDocumentRepository.findInfos(userId);
        Map<Long, ReviewStatus> statuses = reviewStatusReader.find(
                infos.stream().map(BaseDocumentInfo::getVersionId).toList());
        for (BaseDocumentInfo info : infos) {
            bases.put(
                    DocType.valueOf(info.getDocType()),
                    toResponse(info, statuses.getOrDefault(info.getVersionId(), ReviewStatus.DONE)));
        }
        return bases;
    }

    /** 그 종류의 베이스를 이 버전으로 정한다. 종류마다 한 줄뿐이라 이전 베이스는 저절로 풀린다. */
    @Transactional
    public Map<DocType, BaseDocumentResponse> set(Long userId, DocType docType, Long versionId) {
        if (docType == DocType.ETC) {
            throw new BusinessException(ErrorCode.INVALID_INPUT);
        }
        // 잠금이 트랜잭션의 첫 조회여야 한다 (lockUser 설명 참고). 삭제와 겹쳐도 한 번에 하나씩 처리된다
        if (storedFileRepository.lockUser(userId).isEmpty()) {
            throw new BusinessException(ErrorCode.LOGIN_REQUIRED); // 로그인한 뒤 탈퇴한 사용자
        }
        DocumentVersion version = documentVersionRepository
                .findByIdAndDocumentUserId(versionId, userId)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND));
        if (version.getDocument().getDocType() != docType) {
            throw new BusinessException(ErrorCode.DOC_TYPE_MISMATCH, "이 종류의 베이스로 정할 수 없는 문서예요.");
        }
        if (baseDocumentRepository.countReviews(versionId) == 0) {
            throw new BusinessException(ErrorCode.REVIEW_REQUIRED);
        }
        // 기본 키가 (회원, 종류)라 없으면 넣고, 있으면 버전만 바꾸고, 같은 버전이면 아무것도 쓰지 않는다
        baseDocumentRepository.save(new BaseDocument(userId, docType, version));
        eventPublisher.publishEvent(new RecommendationStale.User(userId));
        return getAll(userId);
    }

    private static BaseDocumentResponse toResponse(BaseDocumentInfo info, ReviewStatus status) {
        BaseDocumentResponse.Review review = info.getReviewId() == null
                ? null
                : new BaseDocumentResponse.Review(
                        info.getReviewId(),
                        info.getReviewMethod(),
                        status,
                        info.getNormalizedAt().atOffset(ZoneOffset.ofHours(9)));
        return new BaseDocumentResponse(
                info.getDocumentId(), info.getDocumentName(), info.getVersionId(), info.getVersionNo(), review);
    }
}
