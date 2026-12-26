package com.back.domain.posting.crawl;

import java.time.LocalDate;

/**
 * 가져온 페이지에서 읽은 것. 못 찾은 칸은 null.
 *
 * @param description 본문 글자. HTML 은 담지 않는다
 * @param structured 페이지에 채용 공고 정보(JSON-LD JobPosting)가 있었는지
 */
public record PageContent(
        String companyName, String title, LocalDate deadline, String description, boolean structured) {}
