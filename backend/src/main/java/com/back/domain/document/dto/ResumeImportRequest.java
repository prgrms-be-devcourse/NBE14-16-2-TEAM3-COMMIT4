package com.back.domain.document.dto;

import jakarta.validation.constraints.NotNull;

/** 이력서로 채우기 시작 요청 (명세 0-F). */
public record ResumeImportRequest(
        @NotNull(message = "이력서 버전 id가 필요해요.") Long documentVersionId) {}
