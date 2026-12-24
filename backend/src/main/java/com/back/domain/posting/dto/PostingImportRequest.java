package com.back.domain.posting.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.time.LocalDate;

/** 가져온 공고 추가 요청. 회사, 제목, 마감일은 사용자가 고친 값이다. */
public record PostingImportRequest(
        @NotBlank @Size(max = 2000) String url,
        @NotBlank @Size(max = 100) String companyName,
        @NotBlank @Size(max = 200) String title,
        LocalDate deadline) {

    @Schema(hidden = true)
    @AssertTrue(message = "마감일을 확인해 주세요.")
    public boolean isDeadlineInRange() {
        return deadline == null || (deadline.getYear() >= 2000 && deadline.getYear() <= 9999);
    }
}
