package com.back.domain.posting.crawl;

import java.net.URI;

/**
 * 읽은 페이지.
 *
 * @param finalUri 넘김을 따라간 마지막 주소
 */
public record ReadPosting(URI finalUri, PageContent content) {}
