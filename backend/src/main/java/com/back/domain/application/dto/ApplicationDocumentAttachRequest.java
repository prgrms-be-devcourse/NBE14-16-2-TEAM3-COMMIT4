package com.back.domain.application.dto;

import jakarta.validation.constraints.NotNull;

public record ApplicationDocumentAttachRequest(
        @NotNull(message = "붙일 문서를 골라 주세요.") Long documentVersionId) {}
