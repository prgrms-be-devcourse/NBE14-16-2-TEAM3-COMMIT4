package com.back.domain.posting.crawl;

import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import tools.jackson.databind.ObjectMapper;

/**
 * 회사가 직접 만든 채용 화면. 서버가 준 HTML 한 장에서 줄을 고르고, 줄마다 제목과 링크를 뽑는다. 회사마다 다른 것은 설정({@link Site})에 둔다.
 *
 * <p>제목이나 링크를 못 뽑는 줄이 있으면 화면이 바뀐 것으로 보아 마감하지 않는다. 다음 쪽은 읽지 않으므로,
 * 쪽이 나뉘는 화면은 {@link Site#total} 로 모두 받았는지 확인해야 한다.
 */
class HtmlCollector extends AtsCollector {

    // 뽑는 자리가 없이 지원서를 받아 두기만 하는 글
    private static final Pattern POOL_POSTING =
            Pattern.compile("(인재|인력)\\s*(풀|pool|DB)|talent\\s*pool", Pattern.CASE_INSENSITIVE);
    // 2026-03-04, 2026.3.4, 2026/03/04, 2026년 3월 4일
    private static final Pattern DATE =
            Pattern.compile("(20\\d{2})\\s*[.\\-/년]\\s*(\\d{1,2})\\s*[.\\-/월]\\s*(\\d{1,2})");
    private static final Pattern GROUP = Pattern.compile("\\{(\\d)}");

    /**
     * 화면 하나의 설정. 고르는 규칙은 CSS 선택자다. 줄 안에서 찾는 것은 줄({@code row}) 기준이다.
     *
     * @param company 저장할 회사 이름
     * @param listUrl 목록 화면
     * @param row 공고 한 줄
     * @param title 줄 안의 제목
     * @param linkPattern 줄의 링크(href)에서 값을 꺼내는 정규식
     * @param linkTemplate 원문 링크. {@code {1}}, {@code {2}} 자리에 꺼낸 값을 넣는다. 첫 {@code {} 앞까지가 원문 링크 앞부분이다
     * @param experience 줄 안의 경력. 없으면 비운다
     * @param date 줄 안의 접수 기간. 마지막 날짜가 마감일이고, {@code ~} 가 있으면 그 뒤에서만 찾는다. 없으면 상시 채용이다
     * @param place 줄 안의 근무지. 적지 않으면 모두 국내로 본다
     * @param koreanPlaces 근무지 칸에 이 낱말이 있으면 국내다. 지명 표에 있는 이름은 적지 않아도 된다
     * @param total 화면이 알려 주는 전체 건수. 줄 수와 다르면 다 읽지 못한 것으로 본다
     * @param body 상세 화면에서 요건을 뽑을 칸. 없으면 원문을 읽지 않는다
     */
    record Site(
            String company,
            String listUrl,
            String row,
            String title,
            String linkPattern,
            String linkTemplate,
            String experience,
            String date,
            String place,
            List<String> koreanPlaces,
            String total,
            String body) {}

    private final Site site;
    private final URI listUri;
    private final Pattern linkPattern;

    HtmlCollector(String name, Site site, ObjectMapper objectMapper) {
        super(
                "html-" + name,
                site.company(),
                site.linkTemplate().substring(0, site.linkTemplate().indexOf('{')),
                URI.create(site.listUrl()).getHost(),
                objectMapper);
        this.site = site;
        this.listUri = URI.create(site.listUrl());
        this.linkPattern = Pattern.compile(site.linkPattern());
    }

    @Override
    public boolean readsBody() {
        return site.body() != null;
    }

    @Override
    public List<PostingTask> list(CrawlSession session) {
        Document page = session.get(listUri).html();
        List<Element> rows = page.select(site.row());
        boolean complete = site.total() == null || rows.size() == total(page);
        List<Job> jobs = new ArrayList<>();
        for (Element row : rows) {
            String title = textOf(row, site.title());
            String url = link(row);
            if (title.isEmpty() || url == null) {
                complete = false;
                continue;
            }
            String period = textOf(row, site.date());
            if (!POOL_POSTING.matcher(title).find()
                    && !POOL_POSTING.matcher(period).find()) {
                jobs.add(job(row, title, url, period));
            }
        }
        return tasks(session, jobs, complete);
    }

    @Override
    public Optional<String> readBody(CrawlSession session, String url) {
        if (site.body() == null || !url.startsWith(urlPrefix())) {
            return Optional.empty();
        }
        return Optional.ofNullable(session.get(URI.create(url)).html().selectFirst(site.body()))
                .map(AtsCollector::plain);
    }

    private int total(Document page) {
        Element total = page.selectFirst(site.total());
        String digits = total == null ? "" : total.text().replaceAll("\\D", "");
        return digits.isEmpty() ? -1 : Integer.parseInt(digits);
    }

    private static String textOf(Element row, String selector) {
        Element found = selector == null ? null : row.selectFirst(selector);
        return found == null ? "" : found.text().strip();
    }

    /** 줄에서 만든 원문 링크. 줄 자체나 줄 안의 링크가 정규식에 맞지 않으면 null. */
    private String link(Element row) {
        Element anchor = row.selectFirst("a[href]");
        if (anchor == null) {
            return null;
        }
        Matcher found = linkPattern.matcher(anchor.attr("href"));
        if (!found.find()) {
            return null;
        }
        return GROUP.matcher(site.linkTemplate())
                .replaceAll(group -> Matcher.quoteReplacement(found.group(Integer.parseInt(group.group(1)))));
    }

    private Job job(Element row, String title, String url, String period) {
        String deadline = "";
        // '~' 가 있으면 뒤쪽이 끝나는 날이다. 거기 날짜가 없으면 끝이 정해지지 않은 것이다.
        for (Matcher date = DATE.matcher(period.substring(period.lastIndexOf('~') + 1)); date.find(); ) {
            deadline = "%s-%02d-%02dT00:00:00+09:00"
                    .formatted(date.group(1), Integer.parseInt(date.group(2)), Integer.parseInt(date.group(3)));
        }
        String place = textOf(row, site.place());
        boolean korean = site.place() == null
                || (site.koreanPlaces() != null && site.koreanPlaces().stream().anyMatch(place::contains));
        String experience = textOf(row, site.experience());
        return new Job(
                title,
                url,
                korean,
                false,
                place.isEmpty() ? List.of() : List.of(place),
                false,
                deadline,
                experience.isEmpty() ? null : experience);
    }
}
