package com.back.domain.document.dto;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.web.multipart.MultipartFile;

public record VersionUploadRequest(
        @NotNull(message = "파일을 골라 주세요.") MultipartFile file,

        @Size(max = 500, message = "메모는 500자까지 쓸 수 있어요.") String memo) {}
