package com.back.domain.posting.crawl;

import java.io.IOException;

/** 페이지가 정해 둔 크기를 넘었다. */
class PageTooLargeException extends IOException {

    private static final long serialVersionUID = 1L;

    PageTooLargeException(Throwable cause) {
        super("본문이 너무 큼", cause);
    }
}
