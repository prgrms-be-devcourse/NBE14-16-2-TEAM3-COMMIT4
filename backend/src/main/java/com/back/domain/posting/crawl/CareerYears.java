package com.back.domain.posting.crawl;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 경력 조건 원문에서 읽은 연차 구간. "신입", "3년 이상", "5년 이하", "3~5년"처럼 분명할 때만 읽는다.
 *
 * <p>"경력 무관", "협의", "신입·경력"처럼 애매하면 둘 다 null 이다.
 *
 * @param min 하한. 신입은 0
 * @param max 상한. null 이면 상한 없음
 */
record CareerYears(Integer min, Integer max) {

    private static final CareerYears UNKNOWN = new CareerYears(null, null);
    private static final int LIMIT = 60;

    private static final Pattern AT_LEAST = Pattern.compile("(?:경력)?\\s*(\\d{1,2})\\s*년\\s*이상");
    private static final Pattern AT_MOST = Pattern.compile("(?:경력)?\\s*(\\d{1,2})\\s*년\\s*이하");
    private static final Pattern BETWEEN =
            Pattern.compile("(?:경력)?\\s*(\\d{1,2})\\s*년?\\s*[~∼～\\-–]\\s*(\\d{1,2})\\s*년");

    static CareerYears parse(String experience) {
        if (experience == null) {
            return UNKNOWN;
        }
        String text = experience.strip();
        if (text.equals("신입")) {
            return new CareerYears(0, 0);
        }
        Matcher matcher = AT_LEAST.matcher(text);
        if (matcher.matches()) {
            return of(number(matcher, 1), null);
        }
        matcher = AT_MOST.matcher(text);
        if (matcher.matches()) {
            return of(0, number(matcher, 1));
        }
        matcher = BETWEEN.matcher(text);
        return matcher.matches() ? of(number(matcher, 1), number(matcher, 2)) : UNKNOWN;
    }

    private static int number(Matcher matcher, int group) {
        return Integer.parseInt(matcher.group(group));
    }

    // DB 가 받는 범위를 벗어나면 잘못 읽은 것으로 본다.
    private static CareerYears of(int min, Integer max) {
        boolean valid = min <= LIMIT && (max == null || (max >= min && max <= LIMIT));
        return valid ? new CareerYears(min, max) : UNKNOWN;
    }
}
