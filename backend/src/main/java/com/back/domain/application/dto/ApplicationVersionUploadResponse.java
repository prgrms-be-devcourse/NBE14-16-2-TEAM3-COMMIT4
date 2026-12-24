package com.back.domain.application.dto;

public record ApplicationVersionUploadResponse(Long id, int versionNo, String fileName, boolean askApplyToBase) {}
