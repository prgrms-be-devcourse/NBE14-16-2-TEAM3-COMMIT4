package com.back.domain.document.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record DocumentRenameRequest(
        @NotBlank(message = "문서 이름을 입력해 주세요.") @Size(max = 100, message = "문서 이름은 100자까지 쓸 수 있어요.")
        String name) {}
