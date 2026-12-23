package com.back.domain.posting.crawl;

/**
 * 수집 중의 문제. 메시지에는 주소와 상태 코드만 담는다. 응답 내용은 넣지 않는다(본문이 로그에 남으면 안 된다).
 */
public class CrawlException extends RuntimeException {

    public enum Reason {
        /** robots.txt 가 막았거나 읽지 못했다. */
        ROBOTS,
        /** 상대가 접속을 막았다(403, 429). 이번 실행을 멈춘다. */
        BLOCKED,
        /** 그 밖의 요청 실패. */
        REQUEST
    }

    private final Reason reason;

    public CrawlException(Reason reason, String message) {
        super(message);
        this.reason = reason;
    }

    public Reason reason() {
        return reason;
    }
}
