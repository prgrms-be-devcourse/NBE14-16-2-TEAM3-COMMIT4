package com.back.domain.posting.crawl;

import java.net.URI;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;
import org.jsoup.nodes.Document;

/** 지어낸 채용 페이지를 읽는 본보기 수집기. 목록에서 주소를 얻고 상세에서 사실 값만 읽는다. */
class FakeSiteCollector implements PostingCollector {

    static final String LIST = "https://jobs.example/careers";

    @Override
    public String key() {
        return "fake-site";
    }

    @Override
    public Set<String> hosts() {
        return Set.of("jobs.example");
    }

    @Override
    public String urlPrefix() {
        return LIST + "/";
    }

    @Override
    public List<PostingTask> list(CrawlSession session) {
        return session.get(URI.create(LIST)).html().select("a.posting").stream()
                .map(link -> link.absUrl("href"))
                .<PostingTask>map(url -> () -> read(session, url))
                .toList();
    }

    private CollectedPosting read(CrawlSession session, String url) {
        Document page = session.get(URI.create(url)).html();
        String deadline = page.select(".deadline").text();
        return new CollectedPosting(
                page.select(".company").text(),
                page.select("h1").text(),
                page.select(".region").text(),
                page.select(".experience").text(),
                deadline.isEmpty() ? null : LocalDate.parse(deadline),
                url);
    }
}
