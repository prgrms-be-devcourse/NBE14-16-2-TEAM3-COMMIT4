package com.back.domain.document.repository;

import com.back.domain.document.entity.ExtractStatus;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;

/** 버전과 그 파일의 정보. 뽑은 글자(extracted_text)는 클 수 있어서 일부러 넣지 않는다. */
public record VersionInfo(
        Long id,
        int versionNo,
        String fileName,
        long sizeBytes,
        LocalDateTime createdAt,
        String memo,
        ExtractStatus extractStatus) {

    /** 버전을 올린 시각. DB 의 시각은 한국 시간이라 +09:00 을 붙인다. */
    public OffsetDateTime uploadedAt() {
        return createdAt.atOffset(ZoneOffset.ofHours(9));
    }

    public boolean extractFailed() {
        return extractStatus == ExtractStatus.FAILED;
    }
}
