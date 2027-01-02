package com.back.domain.posting.crawl;

import com.back.domain.posting.crawl.CrawlException.Reason;
import java.net.URI;
import java.text.Normalizer;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import lombok.extern.slf4j.Slf4j;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Element;
import org.jsoup.nodes.Node;
import org.jsoup.nodes.TextNode;
import org.jsoup.select.NodeTraversor;
import org.jsoup.select.NodeVisitor;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * 여러 회사가 함께 쓰는 채용 시스템의 공개 API. 회사 하나가 수집기 하나라서 켜기, 실패, 마감이 회사별로 나뉜다. 키가 없는 곳이라
 * robots.txt 를 확인한다.
 *
 * <p>회사 이름은 설정의 것을 쓴다. 목록에서는 본문과 담당자 정보를 읽지 않고, 원문은 요건을 정리할 때 공고 한 건씩 읽는다. 예외에는 응답 글을 넣지 않는다. 로그에 남기는 응답 글은 한국이 아니라고
 * 보고 뺀 근무지 가운데 연락처나 주소가 없는 짧은 것뿐이다.
 */
@Slf4j
abstract class AtsCollector implements PostingCollector {

    // 한국 공고만 세므로 회사 하나가 넘길 일이 없는 값
    private static final int MAX_POSTINGS = 1000;
    // 로그 한 줄에 적는 뺀 근무지의 개수와 길이
    private static final int MAX_LOGGED_LOCATIONS = 50;
    private static final int MAX_LOGGED_LENGTH = 50;
    // 이메일이나 계정(@), 주소(://, www., 이름.com 꼴), 전화번호(글자 없이 이어지는 숫자 7개 이상)
    private static final Pattern CONTACT_OR_URL = Pattern.compile(
            "@|://|www\\.|[\\p{L}\\p{Nd}-]\\.[a-z]{2,}|(\\p{Nd}[^\\p{L}\\p{Nd}]*){7}", Pattern.CASE_INSENSITIVE);
    // 이 낱말이 있으면 짧아도 담당자 이름이 적혀 있을 수 있다.
    private static final Pattern CONTACT_WORD = Pattern.compile("담당|문의|연락|contact|recruiter", Pattern.CASE_INSENSITIVE);

    // 뽑는 자리가 없이 지원서를 받아 두기만 하는 글. 바로 뒤에 직무를 뜻하는 말이 이어지면 채용 공고다
    private static final Pattern TALENT_POOL = Pattern.compile(
            "(?:인재\\s*(?:풀|pool)|인력\\s*풀|인재\\s*DB|talent\\s*pool)(?!\\s*(?:운영|관리|담당|매니저))", Pattern.CASE_INSENSITIVE);

    // 회사 하나의 원문을 하루에 읽는 횟수. 실패한 읽기는 AI 호출 상한에 안 들어가 따로 막는다.
    private static final int DAILY_BODY_READS = 200;
    // 글로 바꿀 때 앞뒤에서 줄을 바꾸는 태그
    private static final Set<String> BLOCKS = Set.of(
            "p",
            "div",
            "ul",
            "ol",
            "li",
            "br",
            "tr",
            "table",
            "h1",
            "h2",
            "h3",
            "h4",
            "h5",
            "h6",
            "dl",
            "dt",
            "dd",
            "section",
            "article",
            "main",
            "aside",
            "blockquote",
            "pre",
            "hr");
    // 표의 칸은 줄을 바꾸지 않고 띄운다. 붙으면 "담당자홍길동" 처럼 되어 이름을 가려낼 수 없다.
    private static final Set<String> CELLS = Set.of("td", "th");

    private static final ZoneId KOREA = ZoneId.of("Asia/Seoul");

    private final String key;
    private final String companyName;
    private final String linkPrefix;
    private final String host;
    private final ObjectMapper objectMapper;

    AtsCollector(String key, String companyName, String linkPrefix, String host, ObjectMapper objectMapper) {
        this.key = key;
        this.companyName = companyName;
        this.linkPrefix = linkPrefix;
        this.host = host;
        this.objectMapper = objectMapper;
    }

    @Override
    public String key() {
        return key;
    }

    @Override
    public Set<String> hosts() {
        return Set.of(host);
    }

    @Override
    public String urlPrefix() {
        return linkPrefix;
    }

    @Override
    public int maxPostings() {
        return MAX_POSTINGS;
    }

    @Override
    public boolean readsBody() {
        return true;
    }

    @Override
    public int dailyBodyReads() {
        return DAILY_BODY_READS;
    }

    /** 글이 그림뿐인 공고가 있어, 빈 글은 읽기 실패가 아니다. */
    @Override
    public boolean bodyMayBeEmpty() {
        return true;
    }

    /** 원문 링크에서 앞부분을 뗀 공고 번호. */
    String postingNumber(String url) {
        return url.substring(linkPrefix.length());
    }

    /**
     * HTML 을 글로. 연락처를 줄 끝까지 지우고 나열한 항목을 줄로 가리므로, 블록마다 줄을 바꾸고 목록 항목은 '- ' 로 시작한다.
     */
    static String plain(String html) {
        return plain(Jsoup.parseBodyFragment(html).body());
    }

    static String plain(Element root) {
        StringBuilder text = new StringBuilder();
        NodeTraversor.traverse(
                new NodeVisitor() {
                    @Override
                    public void head(Node node, int depth) {
                        if (node instanceof TextNode words) {
                            text.append(words.getWholeText().replaceAll("[\\s\u00a0]+", " "));
                        } else if (CELLS.contains(node.nodeName())) {
                            text.append(' ');
                        } else if (BLOCKS.contains(node.nodeName())) {
                            text.append(node.nodeName().equals("li") ? "\n- " : "\n");
                        }
                    }

                    @Override
                    public void tail(Node node, int depth) {
                        if (BLOCKS.contains(node.nodeName())) {
                            text.append('\n');
                        }
                    }
                },
                root);
        // 항목 안의 문단 때문에 표시만 남은 줄은 다음 줄에 붙인다.
        return text.toString()
                .replaceAll("(?m)^- *\\n\\s*", "- ")
                .lines()
                .map(line -> line.replaceAll(" {2,}", " ").strip())
                .filter(line -> !line.isEmpty() && !line.equals("-"))
                .collect(Collectors.joining("\n"));
    }

    /** 읽지 못하는 응답이면 이번 회차를 멈춘다. */
    JsonNode read(CrawlSession session, URI uri) {
        return read(uri, session.get(uri).text());
    }

    JsonNode read(URI uri, String text) {
        try {
            return objectMapper.readTree(text);
        } catch (JacksonException e) {
            throw unreadable(uri);
        }
    }

    static CrawlException unreadable(URI uri) {
        return new CrawlException(Reason.REQUEST, uri, 200);
    }

    static boolean isTalentPool(String title) {
        return TALENT_POOL.matcher(title).find();
    }

    static String text(JsonNode node) {
        return node.asString("").strip();
    }

    /** 근무지와 나라 칸은 글자만 받는다. 숫자 같은 것을 글자로 바꾸면 해외로 잘못 거른다. */
    static String placeText(JsonNode node) {
        return node.isString() ? text(node) : "";
    }

    /** 비어 있지 않은데 글자도 아닌 값. */
    static boolean notText(JsonNode node) {
        return !node.isString() && !node.isNull() && !node.isMissingNode();
    }

    /**
     * 한국 근무지의 공고만 작업으로 만든다. 마감은 걸러 낸 공고까지 넣은 회사 목록에 없는 것만 한다. 근무지 이름만 바뀐 공고를 내려간 것으로 보지
     * 않으려는 것이다.
     *
     * @param complete 목록을 빠짐없이 받았는지. 아니면 실패 하나를 남겨 사라진 공고를 판단하지 않게 한다
     */
    List<PostingTask> tasks(CrawlSession session, List<Job> jobs, boolean complete) {
        // 근무지를 알 수 없는 공고는 해외인지 가릴 수 없다. 그대로 거르면 있던 공고가 사라진 것으로 보인다.
        complete &= jobs.stream().allMatch(Job::locationKnown);
        List<PostingTask> tasks = new ArrayList<>();
        List<Job> dropped = new ArrayList<>();
        for (Job job : jobs) {
            if (job.korean() || KoreanLocations.isKorean(job.locations())) {
                tasks.add(() -> posting(job));
            } else {
                dropped.add(job);
            }
        }
        logDropped(dropped.stream().filter(job -> !job.foreign()).toList());
        // 담는 공고의 링크는 저장할 때 본다. 걸러 낸 공고의 링크가 틀리면 어느 공고가 남아 있는지 알 수 없다.
        complete &= dropped.stream().allMatch(job -> isOwnLink(job.url()));
        if (complete) {
            session.addListed(jobs.stream()
                    .flatMap(job -> PostingSaver.normalize(job.url()).stream())
                    .toList());
        } else {
            tasks.add(() -> {
                throw new IllegalStateException("목록을 다 받지 못함");
            });
        }
        return tasks;
    }

    /** 모르는 한국 지명이면 지명 표(KoreanLocations)에 더할 수 있게 남긴다. 해외 지명과 가릴 수 없어 함께 적힌다. */
    private void logDropped(List<Job> dropped) {
        Map<Boolean, List<String>> locations = dropped.stream()
                .flatMap(job -> job.locations().stream())
                // 전각 글자를 맞추고, 줄바꿈 같은 글자로 로그의 줄이 나뉘지 않게 한다.
                .map(location -> Normalizer.normalize(location, Normalizer.Form.NFKC)
                        .replaceAll("[\\s\\p{C}]+", " ")
                        .strip())
                .filter(location -> !location.isEmpty())
                .distinct()
                .sorted()
                .collect(Collectors.partitioningBy(AtsCollector::loggable));
        List<String> shown = locations.get(true);
        int hidden = locations.get(false).size();
        if (!shown.isEmpty() || hidden > 0) {
            log.info(
                    "한국이 아니라고 보고 뺀 근무지 collector={} kinds={} hidden={} locations=[{}]",
                    key,
                    shown.size(),
                    hidden,
                    String.join(" | ", shown.subList(0, Math.min(shown.size(), MAX_LOGGED_LOCATIONS))));
        }
    }

    /** 근무지 칸에 연락처나 안내 글이 적혀 있을 수 있다. */
    private static boolean loggable(String location) {
        return location.length() <= MAX_LOGGED_LENGTH
                && !CONTACT_OR_URL.matcher(location).find()
                && !CONTACT_WORD.matcher(location).find();
    }

    private CollectedPosting posting(Job job) {
        if (!isOwnLink(job.url())) {
            throw new IllegalStateException("이 회사의 주소가 아님");
        }
        return new CollectedPosting(
                companyName,
                job.title(),
                KoreanLocations.region(job.locations()),
                job.experience(),
                job.deadline(),
                job.url(),
                null);
    }

    /** 원문 링크가 이 회사의 앞부분 아래인지. 틀은 https 만 보므로 남의 주소는 여기서 거른다. */
    private boolean isOwnLink(String url) {
        return PostingSaver.normalize(url)
                .filter(link -> link.toLowerCase(Locale.ROOT).startsWith(linkPrefix.toLowerCase(Locale.ROOT)))
                // '..' 로 앞부분을 벗어나는 주소(%2e 로 적은 것도)
                .filter(link ->
                        Arrays.stream(URI.create(link).getPath().split("/")).noneMatch(part -> part.equals("..")))
                .isPresent();
    }

    /**
     * 응답 항목 가운데 쓰는 값만.
     *
     * @param korean 시스템의 나라 칸이 한국인지
     * @param foreign 시스템의 나라 칸에 다른 나라가 적혀 있는지
     * @param malformed 근무지나 나라 칸에 글자가 아닌 값이 있는지
     * @param deadlineText 마감 시각. 없으면 빈 글자
     * @param experience 경력 조건. 알려 주지 않으면 null
     */
    record Job(
            String title,
            String url,
            boolean korean,
            boolean foreign,
            List<String> locations,
            boolean malformed,
            String deadlineText,
            String experience) {

        /** 경력 조건을 알려 주지 않는 시스템. */
        Job(
                String title,
                String url,
                boolean korean,
                boolean foreign,
                List<String> locations,
                boolean malformed,
                String deadlineText) {
            this(title, url, korean, foreign, locations, malformed, deadlineText, null);
        }

        boolean locationKnown() {
            return !malformed && (korean || foreign || locations.stream().anyMatch(location -> !location.isEmpty()));
        }

        LocalDate deadline() {
            return deadlineText.isEmpty()
                    ? null
                    : OffsetDateTime.parse(deadlineText)
                            .atZoneSameInstant(KOREA)
                            .toLocalDate();
        }
    }
}
