package com.back.domain.document.dto;

import com.back.domain.document.entity.DocType;

/** 검토 결과 확인 후 저장 응답 (명세 3-16). */
public record ReviewConfirmResponse(
        Long reviewId, Long documentVersionId, DocType docType, boolean isBase, boolean careerProfileSaved) {}
