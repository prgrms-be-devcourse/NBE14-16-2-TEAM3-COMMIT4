package com.back.domain.posting.crawl;

/** 눈에 보이는 글자가 하나라도 있는지 보는 규칙. */
public final class VisibleText {

    // 빈칸, 제어 문자, 폭 없는 문자, 한글 채움 문자만으로 된 글은 맞지 않는다.
    public static final String PATTERN = "(?s).*[^\\p{Z}\\p{Cc}\\p{Cf}\\u115F\\u1160\\u3164\\uFFA0].*";

    private VisibleText() {}
}
