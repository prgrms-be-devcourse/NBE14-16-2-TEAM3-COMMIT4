package com.back.domain.posting.crawl;

import org.springframework.stereotype.Component;

/**
 * 가져오기에서 오너 결정을 기다리는 두 가지. 답이 오면 여기만 고친다.
 *
 * <ul>
 *   <li>무엇을 채용 공고로 볼지: 지금은 티켓 문구대로 제목이 있으면 공고다.
 *   <li>약관이 자동 읽기를 금지한 곳: 지금은 막는 호스트가 없다.
 * </ul>
 */
@Component
public class ImportPolicy {

    /** 이 호스트를 읽어도 되는지. */
    public boolean allowsHost(String host) {
        return true;
    }

    /** 제목이 있는 페이지를 채용 공고로 볼지. */
    public boolean isJobPosting(PageContent content) {
        return true;
    }
}
