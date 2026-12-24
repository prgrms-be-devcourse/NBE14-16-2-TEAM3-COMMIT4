package com.back.domain.application.dto;

import jakarta.validation.constraints.NotNull;
import org.springframework.web.multipart.MultipartFile;

public record ApplicationVersionUploadRequest(
        @NotNull(message = "파일을 골라 주세요.") MultipartFile file) {}
