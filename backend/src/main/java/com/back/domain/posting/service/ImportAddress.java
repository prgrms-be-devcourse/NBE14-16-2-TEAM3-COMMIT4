package com.back.domain.posting.service;

import com.back.domain.posting.crawl.AsciiAddress;
import com.back.domain.posting.crawl.PostingSaver;
import com.back.domain.posting.crawl.PublicAddress;
import com.back.global.exception.BusinessException;
import com.back.global.exception.ErrorCode;
import java.net.URI;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;

/**
 * 사용자가 넣은 주소를 정리한 것.
 *
 * @param fetch 읽을 주소
 * @param stored 저장할 주소. 추적용 값, 경로 끝의 /, :443, 위치 표시용 '#' 뒤를 뺐다. '#/' 와 '#!' 는 화면을 가르는 경로라 남긴다
 * @param candidates 같은 공고로 볼 저장 주소들. 앞의 것이 먼저다
 */
record ImportAddress(URI fetch, String stored, List<String> candidates) {

    static ImportAddress parse(String url) {
        String normalized = AsciiAddress.of(url)
                .flatMap(ImportAddress::normalize)
                .orElseThrow(() -> new BusinessException(ErrorCode.INVALID_URL));
        URI uri = URI.create(normalized);
        if (!PublicAddress.isAllowedForm(uri)) {
            throw new BusinessException(ErrorCode.INVALID_URL);
        }
        String stored = withoutSlash(hasAnchor(normalized) ? withoutFragment(normalized) : normalized);
        return new ImportAddress(uri, stored, allCandidates(url));
    }

    /** 넘김을 따라간 주소까지 더한 후보. 저장할 수 없는 모양의 마지막 주소는 뺀다. */
    List<String> candidatesWith(URI finalUri) {
        LinkedHashSet<String> all = new LinkedHashSet<>(candidates);
        all.addAll(allCandidates(finalUri.toString()));
        return List.copyOf(all);
    }

    // 수집기는 한글을 바꾸지 않고 저장할 수 있어 넣은 모양 그대로도 찾는다.
    private static List<String> allCandidates(String url) {
        LinkedHashSet<String> all = new LinkedHashSet<>();
        AsciiAddress.of(url).flatMap(ImportAddress::normalize).ifPresent(ascii -> all.addAll(candidatesOf(ascii)));
        normalize(url).ifPresent(raw -> all.addAll(candidatesOf(raw)));
        return List.copyOf(all);
    }

    // 수집기와 같은 정리에 기본 포트 빼기를 더한다. 저장할 주소에서는 뺀다.
    private static Optional<String> normalize(String url) {
        return PostingSaver.normalize(url)
                .map(normalized -> normalized.replaceFirst("^(https://[^/?#]*?):443(?=$|[/?#])", "$1"));
    }

    private static boolean hasAnchor(String url) {
        int hash = url.indexOf('#');
        return hash >= 0 && !url.startsWith("#/", hash) && !url.startsWith("#!", hash);
    }

    private static String withoutFragment(String url) {
        return url.substring(0, url.indexOf('#'));
    }

    // 수집 공고는 끝의 / 가 붙은 채 저장돼 있을 수 있다. 위치 표시는 붙인 채 먼저 찾고(수집기가 붙인 것이 있다) 떼고 찾는다.
    private static List<String> candidatesOf(String url) {
        List<String> candidates = new ArrayList<>();
        for (String form : hasAnchor(url) ? List.of(url, withoutFragment(url)) : List.of(url)) {
            String bare = withoutSlash(form);
            int end = pathEnd(bare);
            String slashed = bare.substring(0, end) + "/" + bare.substring(end);
            // 수집 주소에는 기본 포트가 적혀 있을 수 있다.
            candidates.addAll(List.of(bare, slashed, withPort(bare), withPort(slashed)));
        }
        return List.copyOf(candidates);
    }

    private static String withPort(String url) {
        return url.replaceFirst("^(https://[^/?#]*)", "$1:443");
    }

    private static String withoutSlash(String url) {
        int end = pathEnd(url);
        int cut = end;
        while (cut > "https://".length() && url.charAt(cut - 1) == '/') {
            cut--;
        }
        return url.substring(0, cut) + url.substring(end);
    }

    private static int pathEnd(String url) {
        for (int i = 0; i < url.length(); i++) {
            if (url.charAt(i) == '?' || url.charAt(i) == '#') {
                return i;
            }
        }
        return url.length();
    }
}
