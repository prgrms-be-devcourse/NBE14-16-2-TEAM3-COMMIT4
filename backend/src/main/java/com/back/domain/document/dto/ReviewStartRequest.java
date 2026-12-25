package com.back.domain.document.dto;

import com.fasterxml.jackson.annotation.JsonSubTypes;
import com.fasterxml.jackson.annotation.JsonTypeInfo;

/**
 * 문서 검토 시작 요청 (명세 3-12). {@code method} 를 보고 AI 검토와 직접 쓰기로 나눠 읽는다.
 *
 * <p>{@code method} 가 없거나 목록에 없는 값이면 직접 쓰기로 읽다가 거절한다.
 */
@JsonTypeInfo(use = JsonTypeInfo.Id.NAME, property = "method", visible = true, defaultImpl = ManualReviewRequest.class)
@JsonSubTypes({
    @JsonSubTypes.Type(value = AiReviewRequest.class, name = "AI"),
    @JsonSubTypes.Type(value = ManualReviewRequest.class, name = "MANUAL")
})
public sealed interface ReviewStartRequest permits AiReviewRequest, ManualReviewRequest {}
