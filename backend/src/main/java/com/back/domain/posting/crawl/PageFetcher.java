package com.back.domain.posting.crawl;

import java.io.IOException;
import java.net.URI;

/** 실제로 네트워크를 쓰는 유일한 곳. 테스트는 가짜로 바꿔 끼운다. 넘겨 주는 주소는 따라가지 않는다. */
public interface PageFetcher {

    FetchedPage fetch(URI uri, String userAgent) throws IOException, InterruptedException;

    /**
     * 받은 응답 하나.
     *
     * @param contentType Content-Type 머리글. 없으면 빈 글
     * @param location 다른 주소로 넘기는 응답의 Location. 없으면 null
     */
    @SuppressWarnings("ArrayRecordComponent") // 한 번 읽고 버리는 값이라 같은지 비교하지 않는다
    record FetchedPage(int status, String contentType, String location, byte[] body) {}
}
