package com.back.domain.posting.crawl;

import java.net.URI;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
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

    // 뽑는 자리가 없이 지원서를 받아 두기만 하는 글. 바로 뒤에 직무를 뜻하는 말이 이어지면 채용 공고다. 마이다스와 같은 기준이다
    static final Pattern TALENT_POOL = Pattern.compile(
            "(?:인재\\s*(?:풀|pool)|인력\\s*풀|인재\\s*DB|talent\\s*pool)(?!\\s*(?:운영|관리|담당|매니저))", Pattern.CASE_INSENSITIVE);
    // 기간의 앞뒤를 가르는 표시
    private static final Pattern RANGE = Pattern.compile("[~\\uFF5E\\u301C\\u223C\\u2013\\u2014]");
    // 해가 없는 월과 일: 12.31, 12/31, 12월 31일
    private static final Pattern MONTH_DAY =
            Pattern.compile("(?<![\\d.])(1[0-2]|0?[1-9])\\s*[./월\\-]\\s*(3[01]|[12]\\d|0?[1-9])(?!\\d)");
    // 끝나는 날 자리에 날짜 대신 적어도 되는, 마감일이 없다는 말
    private static final Pattern NO_END = Pattern.compile("상시|수시|채용\\s*시|충원\\s*시");
    // 날짜 뒤에 이것이 오면 그 날짜부터 시작한다는 뜻이다
    private static final Pattern STARTS = Pattern.compile("^\\s*(-|부터)");
    private static final Pattern DIGIT = Pattern.compile("\\d");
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
     * @param date 줄 안의 접수 기간. {@code ~} 뒤(없으면 전체)의 마지막 날짜가 마감일이다. 끝을 확정할 수 없으면 저장해 둔 마감일을 둔다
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
        if (!isOnListHost(site.linkTemplate(), listUri)) {
            throw new IllegalArgumentException("원문 링크 틀은 https 이고 호스트가 목록과 같아야 함: html-" + name);
        }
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
        // 걸러 내기 전의 모든 줄에서 같은 링크를 찾는다. 링크가 겹치면 어느 공고가 빠졌는지 알 수 없다.
        Map<String, Set<String>> titles = new HashMap<>();
        List<Row> read = new ArrayList<>();
        for (Element row : rows) {
            String title = textOf(row, site.title());
            String url = link(row);
            if (title.isEmpty() || url == null) {
                complete = false;
                continue;
            }
            Set<String> same = titles.computeIfAbsent(url.toLowerCase(Locale.ROOT), key -> new HashSet<>());
            complete &= same.isEmpty();
            same.add(title);
            read.add(new Row(row, title, url));
        }
        List<Job> jobs = new ArrayList<>();
        Set<String> added = new HashSet<>();
        Set<String> unknownDeadlines = new HashSet<>();
        for (Row row : read) {
            String key = row.url().toLowerCase(Locale.ROOT);
            // 같은 링크에 제목이 다르면 어느 것이 맞는지 알 수 없어 둘 다 덮어쓰지 않는다.
            if (titles.get(key).size() > 1 || !added.add(key)) {
                continue;
            }
            String period = textOf(row.element(), site.date());
            if (TALENT_POOL.matcher(row.title()).find()
                    || TALENT_POOL.matcher(period).find()) {
                continue;
            }
            String title = ContactRemover.removeAddresses(row.title());
            if (title.isEmpty()) {
                complete = false;
                continue;
            }
            Deadline deadline = site.date() != null && row.element().selectFirst(site.date()) == null
                    ? Deadline.UNKNOWN
                    : deadline(period);
            if (deadline.unknown()) {
                unknownDeadlines.add(row.url());
            }
            jobs.add(job(row.element(), title, row.url(), deadline.date()));
        }
        return tasks(session, jobs, complete).stream()
                .<PostingTask>map(task -> () -> {
                    CollectedPosting posting = task.read();
                    return unknownDeadlines.contains(posting.sourceUrl()) ? posting.withUnknownDeadline() : posting;
                })
                .toList();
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

    /** 줄에서 만든 원문 링크. 줄 자체나 줄 안의 링크가 정규식에 맞지 않거나 목록의 호스트를 벗어나면 null. */
    private String link(Element row) {
        Element anchor = row.selectFirst("a[href]");
        if (anchor == null) {
            return null;
        }
        String href = anchor.attr("href");
        Matcher found = linkPattern.matcher(href);
        if (!found.find() || cutsValue(href, found.start()) || cutsValue(href, found.end())) {
            return null;
        }
        String url = GROUP.matcher(site.linkTemplate())
                .replaceAll(group -> Matcher.quoteReplacement(found.group(Integer.parseInt(group.group(1)))));
        return isOnListHost(url, listUri) ? url : null;
    }

    /** 맞은 곳의 끝이 낱말이나 번호의 중간인지. "no=123A" 를 123 번으로, "xno=1" 을 "no=1" 로 읽지 않는다. */
    private static boolean cutsValue(String href, int at) {
        return at > 0 && at < href.length() && isValue(href.charAt(at - 1)) && isValue(href.charAt(at));
    }

    private static boolean isValue(char letter) {
        return Character.isLetterOrDigit(letter) || letter == '_' || letter == '-';
    }

    /** https 이고 호스트(포트까지)가 목록과 글자 그대로 같은지. 치환 자리가 호스트에 있으면 같을 수 없다. */
    private static boolean isOnListHost(String url, URI list) {
        String start = "https://" + list.getRawAuthority();
        return url.regionMatches(true, 0, start, 0, start.length())
                && url.length() > start.length()
                && "/?".indexOf(url.charAt(start.length())) >= 0;
    }

    /** 접수 기간에서 끝나는 날을 읽는다. */
    private static Deadline deadline(String period) {
        String[] parts = RANGE.split(period, -1);
        String end = parts[parts.length - 1];
        LocalDate date = null;
        int after = 0;
        try {
            for (Matcher found = DATE.matcher(end); found.find(); after = found.end()) {
                date = LocalDate.of(number(found, 1), number(found, 2), number(found, 3));
            }
            if (date != null) {
                // '~' 없이 "2026.12.01 - 채용시까지", "2026.12.01부터" 로 적은 것의 날짜는 시작일이다.
                if (parts.length == 1 && STARTS.matcher(end.substring(after)).find()) {
                    return NO_END.matcher(end.substring(after)).find() ? new Deadline(null, false) : Deadline.UNKNOWN;
                }
                // "2026.12.01 - 12.31" 처럼 뒤에 날짜가 더 있으면 앞의 것은 시작일이다.
                return MONTH_DAY.matcher(end.substring(after)).find() ? Deadline.UNKNOWN : new Deadline(date, false);
            }
            Matcher monthDay = MONTH_DAY.matcher(end);
            if (monthDay.find()) {
                Matcher start = DATE.matcher(parts[0]);
                if (parts.length != 2 || !start.find()) {
                    return Deadline.UNKNOWN;
                }
                LocalDate from = LocalDate.of(number(start, 1), number(start, 2), number(start, 3));
                date = LocalDate.of(from.getYear(), number(monthDay, 1), number(monthDay, 2));
                // 끝이 시작보다 앞이면 해를 넘긴 것이다.
                return new Deadline(date.isBefore(from) ? date.plusYears(1) : date, false);
            }
        } catch (DateTimeException e) {
            return Deadline.UNKNOWN;
        }
        boolean open = end.isBlank()
                || NO_END.matcher(end).find()
                || !DIGIT.matcher(end).find();
        return open ? new Deadline(null, false) : Deadline.UNKNOWN;
    }

    private static int number(Matcher matcher, int group) {
        return Integer.parseInt(matcher.group(group));
    }

    private Job job(Element row, String title, String url, LocalDate deadline) {
        String place = textOf(row, site.place());
        boolean korean = site.place() == null
                || (site.koreanPlaces() != null && site.koreanPlaces().stream().anyMatch(place::contains));
        String experience = ContactRemover.removeAddresses(textOf(row, site.experience()));
        return new Job(
                title,
                url,
                korean,
                false,
                place.isEmpty() ? List.of() : List.of(place),
                false,
                deadline == null ? "" : deadline + "T00:00:00+09:00",
                experience.isEmpty() ? null : experience);
    }

    private record Row(Element element, String title, String url) {}

    /**
     * @param date 마감일. 상시 채용이거나 알 수 없으면 null
     * @param unknown 날짜가 적혀 있을 수 있는데 확정하지 못했는지
     */
    private record Deadline(LocalDate date, boolean unknown) {
        static final Deadline UNKNOWN = new Deadline(null, true);
    }
}
