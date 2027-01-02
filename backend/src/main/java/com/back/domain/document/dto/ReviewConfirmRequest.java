package com.back.domain.document.dto;

import com.back.domain.career.dto.CareerProfileSaveRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;

/**
 * 검토 결과 확인 후 저장 요청 (명세 3-16).
 *
 * @param review 고친 검토 결과 전체. 고친 것이 없으면 null
 * @param registerAsBase 이 버전을 베이스로 정할지. 그 종류의 베이스가 비어 있으면 false 여도 정한다
 * @param careerProfile 저장할 커리어 프로필 전체. null 이면 프로필을 바꾸지 않는다. 이력서만 보낼 수 있다
 */
public record ReviewConfirmRequest(
        @Valid ReviewUpdateRequest review,
        @NotNull(message = "베이스로 정할지 골라 주세요.") Boolean registerAsBase,
        @Valid CareerProfileSaveRequest careerProfile) {}
