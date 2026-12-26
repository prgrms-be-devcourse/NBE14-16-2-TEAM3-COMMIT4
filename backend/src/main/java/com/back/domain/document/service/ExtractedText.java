package com.back.domain.document.service;

import java.text.Normalizer;
import java.util.regex.Pattern;

/** 파일에서 뽑은 글을 견주기 전에 맞추는 규칙. 버전 비교와 AI 가 댄 근거 확인이 함께 쓴다. */
public final class ExtractedText {

    /** 자모로 풀린 한글 한 글자: 첫소리, 가운뎃소리, 있으면 받침. */
    private static final Pattern HANGUL_JAMO = Pattern.compile("[\u1100-\u1112][\u1161-\u1175][\u11A8-\u11C2]?");

    private ExtractedText() {}

    /**
     * 자모로 풀린 한글(NFD)을 합친 글자(NFC)로 맞춘다. 글 전체를 한 번에 바꾸지 않는 까닭은, 글자에 붙는 기호를 길게 이은 글에서
     * 시간이 길이의 제곱으로 늘기 때문이다.
     */
    public static String composeHangul(String text) {
        return HANGUL_JAMO.matcher(text).replaceAll(jamo -> Normalizer.normalize(jamo.group(), Normalizer.Form.NFC));
    }

    /** strip() 과 정규식의 {@code \s} 는 HTML 과 Word 에 흔한 줄 바꿈 없는 공백(&nbsp;)을 공백으로 보지 않는다. */
    public static boolean isSpace(int c) {
        return Character.isWhitespace(c) || Character.isSpaceChar(c);
    }

    /** 문장이 글에 있는지 볼 때 쓰는 모양. 모든 공백과 폭 없는 글자를 빼고 한글을 합친다. 보여 주는 글에는 쓰지 않는다. */
    public static String forSearch(String text) {
        StringBuilder kept = new StringBuilder(text.length());
        text.codePoints()
                .filter(c -> !isSpace(c) && Character.getType(c) != Character.FORMAT)
                .forEach(kept::appendCodePoint);
        return composeHangul(kept.toString());
    }
}
