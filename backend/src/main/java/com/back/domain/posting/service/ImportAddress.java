package com.back.domain.posting.service;

import com.back.domain.posting.crawl.PostingSaver;
import com.back.domain.posting.crawl.PublicAddress;
import com.back.global.exception.BusinessException;
import com.back.global.exception.ErrorCode;
import java.net.URI;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;

/**
 * 사용자가 넣은 주소를 정리한 것.
 *
 * @param fetch 읽을 주소
 * @param stored 저장할 주소. 추적용 값과 경로 끝의 / 를 뺐다
 * @param candidates 같은 공고로 볼 저장 주소들. 앞의 것이 먼저다
 */
record ImportAddress(URI fetch, String stored, List<String> candidates) {

    static ImportAddress parse(String url) {
        String normalized = PostingSaver.normalize(url).orElseThrow(() -> new BusinessException(ErrorCode.INVALID_URL));
        URI uri = URI.create(normalized);
        if (!PublicAddress.isAllowedForm(uri)) {
            throw new BusinessException(ErrorCode.INVALID_URL);
        }
        return new ImportAddress(uri, withoutSlash(normalized), candidatesOf(normalized));
    }

    /** 넘김을 따라간 주소까지 더한 후보. 저장할 수 없는 모양의 마지막 주소는 뺀다. */
    List<String> candidatesWith(URI finalUri) {
        LinkedHashSet<String> all = new LinkedHashSet<>(candidates);
        PostingSaver.normalize(finalUri.toString()).ifPresent(url -> all.addAll(candidatesOf(url)));
        return List.copyOf(all);
    }

    // 수집 공고는 끝의 / 가 붙은 채 저장돼 있을 수 있다. '#' 뒤는 붙인 채 먼저 찾고 떼고 찾는다.
    private static List<String> candidatesOf(String url) {
        List<String> candidates = new ArrayList<>();
        int hash = url.indexOf('#');
        for (String form : hash < 0 ? List.of(url) : List.of(url, url.substring(0, hash))) {
            String bare = withoutSlash(form);
            int end = pathEnd(bare);
            candidates.add(bare);
            candidates.add(bare.substring(0, end) + "/" + bare.substring(end));
        }
        return List.copyOf(candidates);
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
