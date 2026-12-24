package com.back.domain.application.dto;

public record ApplicationDeletePreviewResponse(
        long attachedDocumentCount,
        long applicationVersionCount,
        long scheduleCount,
        long historyCount,
        long analysisCount,
        long exclusiveFileCount) {}
