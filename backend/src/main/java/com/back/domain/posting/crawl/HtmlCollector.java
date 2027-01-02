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

    // 기간의 앞뒤를 가르는 표시
    private static final Pattern RANGE = Pattern.compile("[~\\uFF5E\\u301C\\u223C\\u2013\\u2014]");
    // 해가 없는 월과 일: 12.31, 12/31, 12월 31일
    private static final Pattern MONTH_DAY =
            Pattern.compile("(?<![\\d.])(1[0-2]|0?[1-9])\\s*[./월\\-]\\s*(3[01]|[12]\\d|0?[1-9])(?!\\d)");
    // 끝나는 날 자리에 날짜 대신 적어도 되는, 마감일이 없다는 말
    private static final Pattern NO_END = Pattern.compile("상시|수시|채용\\s*시|충원\\s*시");
    // 날짜 뒤에 붙는 말로 뜻을 바꾸지 않는 것: "일", 마침표, 요일, 시각, 남은 날수
    private static final Pattern DECORATION =
            Pattern.compile("^(?:\\s|\\)|[월화수목금토일]요일|일|\\.|\\(\\s*[월화수목금토일](?:요일)?\\s*\\)"
                    + "|\\(\\s*(?i:mon|tue|wed|thu|fri|sat|sun)\\s*\\)|오전|오후|\\d{1,2}\\s*:\\s*\\d{2}(?::\\d{2})?"
                    + "|\\d{1,2}\\s*시(?:\\s*\\d{1,2}\\s*분)?|D-(?i:day|\\d+))*+");
    // 날짜 뒤에 이것이 오면 그 날짜부터 시작한다는 뜻이다
    private static final Pattern STARTS = Pattern.compile("^(?:-|→|>|부터|시작)");
    // 날짜 앞에 이것이 있으면 시작한 날이거나 글을 올린 날이다
    private static final Pattern STARTED_ON = Pattern.compile("(?:시작|등록일|게시일|작성일|입사일?|발표일?)\\s*[:：]?\\s*$");
    // '~' 뒤의 날짜 앞에 있어도 그 날짜가 끝인 것
    private static final Pattern END_LABEL =
            Pattern.compile("[\\s(\\[']*(?:(?:지원|접수|서류)?\\s*마감(?:일시|일)?\\s*[:：]?)?[\\s(\\[']*");
    // 날짜 뒤에 이것이 오면 접수와 상관없는 날이다
    private static final Pattern OTHER_DATE = Pattern.compile("^\\(?\\s*(?:입사|발표)\\s*(?:일|예정)");
    // 접수 기간 칸에 날짜 없이 이 말만 있으면 끝난 공고다. "채용시 마감" 은 아니다
    private static final Pattern CLOSED_ONLY =
            Pattern.compile("[\\s\\[(]*(?:채용|접수|모집|지원)?\\s*(?:마감|종료)(?:됨)?[\\s\\])]*");
    // 날짜 뒤에 이것만 있으면 그 날짜가 끝이다
    private static final Pattern ENDS = Pattern.compile("^(?:$|까지|(?:지원|접수)?마감|\\(?\\s*채용\\s*시\\s*조기)");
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
     * @param date 줄 안의 접수 기간. {@code ~} 뒤의 첫 날짜(없으면 전체의 마지막 날짜)가 마감일이다. '~' 없이 날짜 하나면 뒤에 아무것도 없거나 '까지', '마감' 일 때만 마감일이다. 끝을 확정할 수 없으면 저장해 둔 마감일을 둔다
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
                linkPrefix(name, site),
                URI.create(site.listUrl()).getHost(),
                objectMapper);
        this.site = site;
        this.listUri = URI.create(site.listUrl());
        if (!isOnListHost(site.linkTemplate(), listUri)) {
            throw new IllegalArgumentException("원문 링크 틀은 https 이고 호스트가 목록과 같아야 함: html-" + name);
        }
        this.linkPattern = Pattern.compile(site.linkPattern());
    }

    /** 원문 링크 틀의 첫 치환 자리 앞까지. */
    private static String linkPrefix(String name, Site site) {
        String template = site.linkTemplate();
        int end = template == null ? -1 : template.indexOf('{');
        if (end < 0) {
            throw new IllegalArgumentException(
                    "link-template 에 {1} 같은 치환 자리가 없음: html-" + name + " (" + site.company() + ")");
        }
        return template.substring(0, end);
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
            // 저장할 때와 같은 모양으로 비교한다. DB 는 주소의 대소문자를 구분하지 않는다.
            String key = PostingSaver.normalize(url)
                    .map(saved -> saved.toLowerCase(Locale.ROOT))
                    .orElse(null);
            if (title.isEmpty() || key == null) {
                complete = false;
                continue;
            }
            Set<String> same = titles.computeIfAbsent(key, first -> new HashSet<>());
            complete &= same.isEmpty();
            same.add(title);
            read.add(new Row(row, title, url, key));
        }
        List<Job> jobs = new ArrayList<>();
        Set<String> added = new HashSet<>();
        Set<String> unknownDeadlines = new HashSet<>();
        for (Row row : read) {
            // 같은 링크에 제목이 다르면 어느 것이 맞는지 알 수 없어 둘 다 덮어쓰지 않는다.
            if (titles.get(row.key()).size() > 1 || !added.add(row.key())) {
                continue;
            }
            String period = textOf(row.element(), site.date());
            if (isTalentPool(row.title()) || isTalentPool(period)) {
                continue;
            }
            // 담으면 닫았던 공고가 마감일 없이 다시 열린다. 담지 않아 열려 있던 공고는 마감한다.
            if (CLOSED_ONLY.matcher(period).matches()) {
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
        try {
            Matcher full = DATE.matcher(end);
            Matcher monthDay = MONTH_DAY.matcher(end);
            boolean hasFull = full.find();
            boolean hasMonthDay = monthDay.find();
            if (parts.length > 1) {
                // '~' 뒤의 첫 날짜가 끝이다. 그 뒤에 적힌 날짜는 보지 않는다.
                if (hasMonthDay && (!hasFull || monthDay.start() < full.start())) {
                    Matcher start = DATE.matcher(parts[0]);
                    if (parts.length != 2 || !start.find()) {
                        return Deadline.UNKNOWN;
                    }
                    LocalDate from = date(start);
                    LocalDate date = LocalDate.of(from.getYear(), number(monthDay, 1), number(monthDay, 2));
                    // 끝이 시작보다 앞이면 해를 넘긴 것이다.
                    return endOfRange(date.isBefore(from) ? date.plusYears(1) : date, end, monthDay);
                }
                if (hasFull) {
                    return endOfRange(date(full), end, full);
                }
            } else if (hasFull) {
                int at;
                int after;
                LocalDate date;
                do {
                    date = date(full);
                    at = full.start();
                    after = full.end();
                } while (full.find());
                String rest = end.substring(after);
                // "2026.12.01 - 12.31" 처럼 뒤에 날짜가 더 있으면 앞의 것은 시작일이다.
                return MONTH_DAY.matcher(rest).find() ? Deadline.UNKNOWN : single(date, end.substring(0, at), rest);
            } else if (hasMonthDay) {
                return Deadline.UNKNOWN;
            }
        } catch (DateTimeException e) {
            return Deadline.UNKNOWN;
        }
        // 마감일이 없다고 적었거나 "2026.12.01 ~" 처럼 끝을 비운 것만 상시 채용이다.
        boolean open = NO_END.matcher(end).find() || (parts.length > 1 && end.isBlank());
        return open ? new Deadline(null, false) : Deadline.UNKNOWN;
    }

    /** '~' 뒤에서 찾은 날짜. 앞뒤의 말이 입사일, 발표일처럼 다른 날을 가리키면 마감일로 쓰지 않는다. */
    private static Deadline endOfRange(LocalDate date, String end, Matcher found) {
        String before = end.substring(0, found.start());
        if (!END_LABEL.matcher(before).matches()) {
            // "~ 채용시까지 (등록일 2026.12.01)" 은 상시 채용이다.
            return NO_END.matcher(before).find() ? new Deadline(null, false) : Deadline.UNKNOWN;
        }
        String rest = DECORATION.matcher(end.substring(found.end())).replaceFirst("");
        return OTHER_DATE.matcher(rest).find() ? Deadline.UNKNOWN : new Deadline(date, false);
    }

    private static LocalDate date(Matcher full) {
        return LocalDate.of(number(full, 1), number(full, 2), number(full, 3));
    }

    /** '~' 없이 날짜 하나만 있는 것. 끝나는 날이라고 볼 수 있을 때만 마감일로 쓴다. */
    private static Deadline single(LocalDate date, String before, String after) {
        String rest = DECORATION.matcher(after).replaceFirst("");
        // "2026.12.01 - 채용시까지", "2026년 12월 1일부터" 의 날짜는 시작일이다.
        boolean start =
                STARTS.matcher(rest).find() || STARTED_ON.matcher(before).find();
        if (!start && ENDS.matcher(rest).find()) {
            return new Deadline(date, false);
        }
        if (NO_END.matcher(rest).find()) {
            return new Deadline(null, false);
        }
        return Deadline.UNKNOWN;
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

    private record Row(Element element, String title, String url, String key) {}

    /**
     * @param date 마감일. 상시 채용이거나 알 수 없으면 null
     * @param unknown 날짜가 적혀 있을 수 있는데 확정하지 못했는지
     */
    private record Deadline(LocalDate date, boolean unknown) {
        static final Deadline UNKNOWN = new Deadline(null, true);
    }
}
