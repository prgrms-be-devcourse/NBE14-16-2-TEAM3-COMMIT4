package com.back.domain.posting.crawl;

import java.net.URI;
import java.time.Clock;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.springframework.stereotype.Component;

/**
 * 인사혁신처 나라일터의 접수 중인 모집 공고. 화면을 읽는다.
 *
 * <p>목록에서 기관명, 제목, 마감일, 원문 링크를, 상세에서 근무지역만 읽는다. 본문, 첨부파일, 담당자 정보는 읽지 않고, 예외에도 화면의
 * 글을 넣지 않는다.
 */
@Component
class GojobsCollector implements PostingCollector {

    private static final String HOST = "www.gojobs.go.kr";
    private static final String DETAIL = "https://" + HOST + "/apmView.do?empmnsn=";
    // searchSdate 를 붙이면 접수 마감이 그날 이후인 공고와 상시채용만 나온다. searchEdate 를 붙이면 상시채용이 빠진다.
    private static final String LIST = "https://" + HOST + "/apmList.do?menuNo=401&selMenuNo=400&searchSdate=";
    private static final String OPEN_ENDED = "상시채용";
    private static final Pattern VIEW = Pattern.compile("fn_apmView\\('\\w+',\\s*'(\\d+)'\\)");
    // 모집이 아닌 알림. "시행계획 공고"는 모집이라 계획만으로는 거르지 않는다.
    private static final Pattern NOTICE =
            Pattern.compile("합격|취소|(전형|면접|시험)\\s*결과|면접\\s*(시험|전형)?\\s*(일정|계획)");

    private final Clock clock;

    GojobsCollector(Clock clock) {
        this.clock = clock;
    }

    @Override
    public String key() {
        return "gojobs";
    }

    @Override
    public Set<String> hosts() {
        return Set.of(HOST);
    }

    @Override
    public String urlPrefix() {
        return DETAIL;
    }

    @Override
    public List<PostingTask> list(CrawlSession session) {
        URI uri = URI.create(LIST + LocalDate.now(clock) + "&pageIndex=1");
        Document page = session.get(uri).html();
        return page.select("table:has(caption:contains(모집공고 리스트)) tr:has(td)").stream()
                .filter(row -> !NOTICE.matcher(row.select("> td:eq(1)").text()).find())
                .<PostingTask>map(row -> () -> posting(session, row))
                .toList();
    }

    private CollectedPosting posting(CrawlSession session, Element row) {
        List<Element> cells = row.select("> td");
        Matcher view = VIEW.matcher(row.select("a[href*=fn_apmView]").attr("href"));
        if (!view.find()) {
            throw new IllegalStateException("공고 번호 없음");
        }
        String deadline = cells.get(4).text();
        String url = DETAIL + view.group(1);
        return new CollectedPosting(
                cells.get(2).text(),
                cells.get(1).text(),
                region(session, URI.create(url)),
                null,
                deadline.equals(OPEN_ENDED) ? null : LocalDate.parse(deadline),
                url);
    }

    /** 근무지마다 첫 낱말(시·도)만 본다. 통째로 보면 "해운대구"가 대구에, "경기도 광주시"가 광주에 걸린다. */
    private String region(CrawlSession session, URI uri) {
        Element label = session.get(uri).html().selectFirst("th:containsOwn(근무지역)");
        if (label == null || label.nextElementSibling() == null) {
            throw new IllegalStateException("근무지역 칸 없음");
        }
        return KoreanLocations.region(Arrays.stream(label.nextElementSibling().text().split(","))
                .map(place -> place.strip().split("\\s+", 2)[0])
                .toList());
    }
}
