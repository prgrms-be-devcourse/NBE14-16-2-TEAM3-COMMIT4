package com.back.domain.posting.crawl;

import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * 수집처 하나. 회사 채용 페이지든 채용 정보 API 든 이 약속을 따른다. 스프링 빈으로 두면 실행기가 찾아 쓴다.
 *
 * <p>수집기는 어디에서 무엇을 읽는지만 안다. 밖으로 나가는 요청은 반드시 {@link CrawlSession} 으로 한다.
 */
public interface PostingCollector {

    /**
     * 공공기관 채용정보 공고의 원문 링크 앞부분. AI 에 실제 글을 보내도 되는 공고를 가르는 데에도 쓴다. 바꾸면 프론트 source-link.ts 도 같이 바꾼다.
     */
    String PUBLIC_JOBS_PREFIX = "https://job.alio.go.kr/recruitview.do?idx=";

    /** 설정과 숫자 이름표에 쓰는 이름. 영문 소문자와 '-'. */
    String key();

    /** 돌 준비가 됐는지. 키처럼 꼭 있어야 하는 값이 없으면 false 로 해서 켜 두어도 돌지 않게 한다. */
    default boolean ready() {
        return true;
    }

    /** 요청해도 되는 호스트. 여기 없는 곳은 요청하지 않는다. */
    Set<String> hosts();

    /** {@link #hosts()} 가운데 키를 받아 쓰는 공식 API 호스트. 여기는 robots.txt 를 확인하지 않는다. 화면을 읽는 곳은 적지 않는다. */
    default Set<String> apiHosts() {
        return Set.of();
    }

    /** 한 번에 저장하는 공고 수의 상한. 넘으면 앞에서부터 저장하고 사라진 공고는 마감하지 않는다. */
    default int maxPostings() {
        return CrawlRunner.MAX_POSTINGS_PER_RUN;
    }

    /**
     * 이 수집기 공고의 원문 링크가 모두 시작하는 앞부분. 다른 수집기의 공고와 겹치지 않게 '/'처럼 끝이 분명하게 적는다. 여기에 들고
     * 목록에서 안 보이는 공고를 마감한다.
     */
    String urlPrefix();

    /** 지금 올라와 있는 공고들. 목록을 끝까지 읽지 못하면 일부만 주지 말고 예외를 던진다. 목록에서 값을 다 얻었으면 작업은 요청 없이 값만 돌려주면 된다. */
    List<PostingTask> list(CrawlSession session);

    /** {@link #readBody} 로 원문을 읽는 법이 있는지. 없는 수집기의 공고는 요건 정리 대상에서 뺀다. */
    default boolean readsBody() {
        return false;
    }

    /**
     * 공고 원문의 본문. 요건을 정리할 때만 부르고, 돌려준 글은 저장하지 않는다. 읽는 법이 없으면 비어 있다. 읽지 못해 던지는 예외의
     * 메시지에도 본문을 넣지 않는다.
     */
    default Optional<String> readBody(CrawlSession session, String url) {
        return Optional.empty();
    }

    /** {@link #readBody} 를 하루에 부를 수 있는 횟수. 호출 한도가 있는 API 만 정한다. */
    default int dailyBodyReads() {
        return Integer.MAX_VALUE;
    }

    /** 잘 읽었는데 글이 빌 수 있는지. 참이면 빈 글을 읽기 실패로 세지 않고 그대로 돌려준다. */
    default boolean bodyMayBeEmpty() {
        return false;
    }

    /** 공고 하나를 읽는 작업. 하나가 실패해도 나머지는 계속한다. */
    @FunctionalInterface
    interface PostingTask {
        CollectedPosting read();
    }
}
