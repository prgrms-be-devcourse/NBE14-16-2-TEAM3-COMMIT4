package com.back.domain.posting.crawl;

import java.io.IOException;
import java.net.URI;
import java.util.Map;

/** 실제로 네트워크를 쓰는 유일한 곳. 테스트는 가짜로 바꿔 끼운다. 넘겨 주는 주소는 따라가지 않는다. */
public interface PageFetcher {

    FetchedPage fetch(URI uri, String userAgent) throws IOException, InterruptedException;

    /** 머리글을 붙여 GET 한다. 수집기가 쓰는 {@link JdkPageFetcher} 만 할 수 있다. */
    default FetchedPage fetch(URI uri, String userAgent, Map<String, String> headers)
            throws IOException, InterruptedException {
        throw new IOException("머리글을 붙인 GET 을 지원하지 않음");
    }

    /** JSON 글을 POST 로 보낸다. 수집기가 쓰는 {@link JdkPageFetcher} 만 할 수 있다. */
    default FetchedPage post(URI uri, String userAgent, Map<String, String> headers, String json)
            throws IOException, InterruptedException {
        throw new IOException("POST 를 지원하지 않음");
    }

    /**
     * 받은 응답 하나.
     *
     * @param contentType Content-Type 머리글. 없으면 빈 글
     * @param location 다른 주소로 넘기는 응답의 Location. 없으면 null
     */
    @SuppressWarnings("ArrayRecordComponent") // 한 번 읽고 버리는 값이라 같은지 비교하지 않는다
    record FetchedPage(int status, String contentType, String location, byte[] body) {}
}
