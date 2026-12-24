package com.back.domain.posting.crawl;

import java.net.URI;

/**
 * 수집 요청의 문제. 메시지는 사유, 주소(물음표 뒤 제외), 상태 코드로만 만든다.
 *
 * <p>글을 받는 생성자는 두지 않는다. 메시지는 로그에 남으므로 페이지 내용이 섞일 길이 없어야 한다.
 */
public final class CrawlException extends RuntimeException {

    public enum Reason {
        /** robots.txt 가 막았거나 읽지 못했다. */
        ROBOTS,
        /** 상대가 접속을 막았다(403, 429). 이번 실행을 멈춘다. */
        BLOCKED,
        /** 그 밖의 요청 실패. */
        REQUEST
    }

    private final Reason reason;

    CrawlException(Reason reason, URI uri) {
        super(reason + " " + describe(uri));
        this.reason = reason;
    }

    CrawlException(Reason reason, URI uri, int status) {
        super(reason + " " + describe(uri) + " status=" + status);
        this.reason = reason;
    }

    public Reason reason() {
        return reason;
    }

    /** API 키가 붙을 수 있어 물음표 뒤는 뺀다. */
    private static String describe(URI uri) {
        return uri.getScheme() + "://" + uri.getHost() + uri.getPath();
    }
}
