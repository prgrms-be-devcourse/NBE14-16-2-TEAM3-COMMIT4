package com.back.domain.document.dto;

/**
 * 문서 올리기 응답.
 *
 * @param autoBase 그 종류의 첫 문서라서, 검토 결과를 저장하면 베이스가 되는지
 * @param reviewStatus 자동 검토를 시작했으면 PROCESSING. 자동 검토는 CM4-10 에서 붙이므로 지금은 항상 null 이다.
 */
public record DocumentUploadResponse(
        Long documentId, VersionUploadResponse version, boolean autoBase, String reviewStatus) {}
