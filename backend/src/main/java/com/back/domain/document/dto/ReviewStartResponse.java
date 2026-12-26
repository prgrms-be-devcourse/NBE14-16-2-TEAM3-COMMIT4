package com.back.domain.document.dto;

import com.back.domain.document.entity.ReviewStatus;

/** AI 검토를 시작했다는 응답. 결과는 이 버전으로 검토 상태(명세 3-13)를 불러 기다린다. */
public record ReviewStartResponse(Long documentVersionId, ReviewStatus status) {}
