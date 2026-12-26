package com.back.domain.posting.dto;

import com.back.domain.posting.crawl.VisibleText;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.time.LocalDate;

/** 가져온 공고 추가 요청. 회사, 제목, 마감일은 사용자가 고친 값이다. */
public record PostingImportRequest(
        @NotBlank @Size(max = 2000) String url,

        @NotNull @Pattern(regexp = VisibleText.PATTERN, message = BLANK) @Size(max = 100)
        String companyName,

        @NotNull @Pattern(regexp = VisibleText.PATTERN, message = BLANK) @Size(max = 200)
        String title,

        LocalDate deadline) {

    // 빈 값과 같은 문구를 쓴다.
    private static final String BLANK = "{jakarta.validation.constraints.NotBlank.message}";

    @Schema(hidden = true)
    @AssertTrue(message = "마감일을 확인해 주세요.")
    public boolean isDeadlineInRange() {
        return deadline == null || (deadline.getYear() >= 2000 && deadline.getYear() <= 9999);
    }
}
