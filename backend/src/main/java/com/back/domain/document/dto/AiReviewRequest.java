package com.back.domain.document.dto;

import com.back.domain.document.entity.ReviewMethod;

/** AI 검토 시작 요청. 다른 칸은 받지 않는다. */
public record AiReviewRequest(ReviewMethod method) implements ReviewStartRequest {}
