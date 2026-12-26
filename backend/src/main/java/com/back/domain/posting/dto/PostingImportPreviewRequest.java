package com.back.domain.posting.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** 공고 주소 읽기 요청. */
public record PostingImportPreviewRequest(
        @NotBlank @Size(max = 2000) String url) {}
