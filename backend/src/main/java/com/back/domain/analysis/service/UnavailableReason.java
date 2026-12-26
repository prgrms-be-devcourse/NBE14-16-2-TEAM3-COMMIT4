package com.back.domain.analysis.service;

import lombok.Getter;
import lombok.RequiredArgsConstructor;

/** 분석할 수 없는 이유. 문장은 화면에 그대로 띄우고, 이름은 그라파나의 이름표로 쓴다. */
@Getter
@RequiredArgsConstructor
enum UnavailableReason {
    TEXT_NOT_EXTRACTED("글자를 읽지 못한 문서가 있어요."),
    REQUIREMENT_FAILED("공고의 요건을 정리하지 못했어요."),
    NO_REQUIRED_REQUIREMENT("공고에 필수 요건이 없어요.");

    private final String message;
}
