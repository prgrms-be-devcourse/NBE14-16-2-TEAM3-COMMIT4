package com.back.domain.document.dto;

import com.back.domain.document.entity.DocType;
import com.back.domain.document.entity.ReviewMethod;
import com.back.domain.document.entity.ReviewStatus;
import java.time.OffsetDateTime;
import java.util.List;

/** 문서 상세. 버전은 최신 순, 붙인 지원은 최근에 만든 순이다. */
public record DocumentDetailResponse(
        Long id, DocType docType, String name, List<Version> versions, List<AttachedApplication> attachedApplications) {

    /**
     * 버전 하나.
     *
     * @param attachedCount 이 버전을 붙인 지원 수
     * @param deletable 지원에 붙였거나 베이스인 버전은 false
     * @param review 이 버전의 검토. 검토한 적이 없으면 null
     */
    public record Version(
            Long id,
            int versionNo,
            String fileName,
            long sizeBytes,
            OffsetDateTime uploadedAt,
            String memo,
            boolean isBase,
            boolean extractFailed,
            long attachedCount,
            boolean deletable,
            Review review) {}

    /** 버전의 검토. 저장된 결과가 없으면(진행 중, 실패) id 와 method 는 null 이다. */
    public record Review(Long id, ReviewMethod method, ReviewStatus status) {}

    /**
     * 이 문서를 붙인 지원.
     *
     * @param versionNo 붙인 내 문서의 버전 번호
     */
    public record AttachedApplication(
            Long applicationId,
            Long postingId,
            String companyName,
            String postingTitle,
            int versionNo,
            String status) {}
}
