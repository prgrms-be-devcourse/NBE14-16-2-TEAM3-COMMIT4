package com.back.domain.document.dto;

import jakarta.validation.constraints.NotNull;

public record BaseDocumentRequest(
        @NotNull(message = "베이스로 정할 버전을 골라 주세요.") Long documentVersionId) {}
