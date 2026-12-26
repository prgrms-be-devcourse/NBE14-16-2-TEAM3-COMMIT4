package com.back.domain.posting.dto;

/**
 * 가져온 공고 추가 응답.
 *
 * @param created 공고를 새로 만들었는지
 * @param reused 다른 사람이 정리해 둔 요건을 다시 썼는지
 */
public record PostingImportResponse(Long postingId, Long applicationId, boolean created, boolean reused) {}
