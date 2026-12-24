package com.back.domain.schedule.entity;

import lombok.Getter;
import lombok.RequiredArgsConstructor;

@Getter
@RequiredArgsConstructor
public enum ScheduleKind {
    CODING_TEST("코딩 테스트"),
    INTERVIEW("면접"),
    ETC("기타");

    private final String label;
}
