package com.back.domain.posting.crawl;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.nio.charset.Charset;
import java.nio.charset.IllegalCharsetNameException;
import java.nio.charset.StandardCharsets;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;

/** 받아 온 응답. 메모리에만 있고 디스크에 저장하지 않는다. */
public final class Page {

    private static final Pattern CHARSET = Pattern.compile("(?i)charset=\"?([\\w\\-]+)");

    private final URI uri;
    private final String contentType;
    private final byte[] body;

    Page(URI uri, String contentType, byte[] body) {
        this.uri = uri;
        this.contentType = contentType;
        this.body = body;
    }

    /** 넘김을 따라간 마지막 주소. */
    URI uri() {
        return uri;
    }

    String contentType() {
        return contentType;
    }

    /** HTML 로 읽는다. 글자 인코딩은 머리글, 없으면 문서의 meta 를 따른다(EUC-KR 사이트가 있다). */
    public Document html() {
        try {
            return Jsoup.parse(new ByteArrayInputStream(body), charsetName(), uri.toString());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** 글 그대로 읽는다. JSON API 는 UTF-8 이다. */
    String text() {
        return new String(body, StandardCharsets.UTF_8);
    }

    private String charsetName() {
        Matcher matcher = CHARSET.matcher(contentType);
        if (!matcher.find()) {
            return null;
        }
        try {
            return Charset.isSupported(matcher.group(1)) ? matcher.group(1) : null;
        } catch (IllegalCharsetNameException e) {
            // 머리글은 남이 적은 값이다. 모르는 이름이면 문서의 meta 를 따른다.
            return null;
        }
    }
}
