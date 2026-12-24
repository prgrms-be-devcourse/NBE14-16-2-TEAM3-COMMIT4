package com.back.domain.document.service;

import com.back.domain.document.dto.BaseDocumentResponse;
import com.back.domain.document.entity.DocType;
import com.back.domain.document.repository.BaseDocumentInfo;
import com.back.domain.document.repository.BaseDocumentRepository;
import java.time.ZoneOffset;
import java.util.EnumMap;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 베이스 문서 보기 (명세 3-11). */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class BaseDocumentService {

    private final BaseDocumentRepository baseDocumentRepository;

    /** 세 종류를 항상 준다. 베이스가 없는 종류는 null 이다. */
    public Map<DocType, BaseDocumentResponse> getAll(Long userId) {
        Map<DocType, BaseDocumentResponse> bases = new EnumMap<>(DocType.class);
        bases.put(DocType.RESUME, null);
        bases.put(DocType.PORTFOLIO, null);
        bases.put(DocType.COVER_LETTER, null);
        for (BaseDocumentInfo info : baseDocumentRepository.findInfos(userId)) {
            bases.put(DocType.valueOf(info.getDocType()), toResponse(info));
        }
        return bases;
    }

    private static BaseDocumentResponse toResponse(BaseDocumentInfo info) {
        BaseDocumentResponse.Review review = info.getReviewId() == null
                ? null
                : new BaseDocumentResponse.Review(
                        info.getReviewId(),
                        info.getReviewMethod(),
                        "DONE",
                        info.getNormalizedAt().atOffset(ZoneOffset.ofHours(9)));
        return new BaseDocumentResponse(
                info.getDocumentId(), info.getDocumentName(), info.getVersionId(), info.getVersionNo(), review);
    }
}
