package com.back.domain.posting.crawl;

import java.util.List;
import java.util.Set;

/**
 * 수집처 하나. 회사 채용 페이지든 채용 정보 API 든 이 약속을 따른다. 스프링 빈으로 두면 실행기가 찾아 쓴다.
 *
 * <p>수집기는 어디에서 무엇을 읽는지만 안다. 밖으로 나가는 요청은 반드시 {@link CrawlSession} 으로 한다.
 */
public interface PostingCollector {

    /** 설정과 숫자 이름표에 쓰는 이름. 영문 소문자와 '-'. */
    String key();

    /** 요청해도 되는 호스트. 여기 없는 곳은 요청하지 않는다. */
    Set<String> hosts();

    /** 지금 올라와 있는 공고들. 목록에서 값을 다 얻었으면 작업은 요청 없이 값만 돌려주면 된다. */
    List<PostingTask> list(CrawlSession session);

    /** 공고 하나를 읽는 작업. 하나가 실패해도 나머지는 계속한다. */
    @FunctionalInterface
    interface PostingTask {
        CollectedPosting read();
    }
}
