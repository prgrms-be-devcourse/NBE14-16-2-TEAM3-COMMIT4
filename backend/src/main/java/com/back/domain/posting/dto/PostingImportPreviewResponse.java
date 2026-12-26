package com.back.domain.posting.dto;

import java.time.LocalDate;

/**
 * 공고 주소 읽기 응답. 못 찾은 칸은 null.
 *
 * @param url 정리한 주소
 * @param existingPostingId 같은 주소의 수집 공고나 내 공고. 남이 가져온 공고는 주지 않는다
 */
public record PostingImportPreviewResponse(
        String url, String companyName, String title, LocalDate deadline, Long existingPostingId) {}
