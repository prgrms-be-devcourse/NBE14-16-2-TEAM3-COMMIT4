package com.back.domain.document.dto;

import com.back.domain.document.entity.DocType;

/**
 * 문서 삭제 결과.
 *
 * @param clearedBaseType 베이스 문서였으면 이제 베이스가 빈 종류, 아니면 null
 */
public record DocumentDeleteResponse(DocType clearedBaseType) {}
