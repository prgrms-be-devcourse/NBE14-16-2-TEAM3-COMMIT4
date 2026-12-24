package com.back.domain.posting.crawl;

import com.back.domain.posting.crawl.CrawlException.Reason;
import java.net.URI;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import lombok.extern.slf4j.Slf4j;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * 여러 회사가 함께 쓰는 채용 시스템의 공개 API. 회사 하나가 수집기 하나라서 켜기, 실패, 마감이 회사별로 나뉜다. 키가 없는 곳이라
 * robots.txt 를 확인한다.
 *
 * <p>회사 이름은 설정의 것을 쓴다. 응답의 본문과 담당자 정보는 읽지 않고, 예외에도 응답 글을 넣지 않는다. 로그에 남기는 응답 글은 한국이 아니라고
 * 보고 뺀 근무지뿐이다.
 */
@Slf4j
abstract class AtsCollector implements PostingCollector {

    // 한국 공고만 세므로 회사 하나가 넘길 일이 없는 값
    private static final int MAX_POSTINGS = 1000;
    // 로그 한 줄에 적는 뺀 근무지의 개수와 길이
    private static final int MAX_LOGGED_LOCATIONS = 50;
    private static final int MAX_LOGGED_LENGTH = 50;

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

    /** 읽지 못하는 응답이면 이번 회차를 멈춘다. */
    JsonNode read(CrawlSession session, URI uri) {
        String text = session.get(uri).text();
        try {
            return objectMapper.readTree(text);
        } catch (JacksonException e) {
            throw unreadable(uri);
        }
    }

    static CrawlException unreadable(URI uri) {
        return new CrawlException(Reason.REQUEST, uri, 200);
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
     * 한국 근무지의 공고만 작업으로 만든다.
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
            } else if (!job.foreign()) {
                dropped.add(job);
            }
        }
        logDropped(dropped);
        if (!complete) {
            tasks.add(() -> {
                throw new IllegalStateException("목록을 다 받지 못함");
            });
        } else if (tasks.isEmpty() && !jobs.isEmpty()) {
            session.markNoneToCollect();
        }
        return tasks;
    }

    /** 모르는 한국 지명이면 지명 표(KoreanLocations)에 더할 수 있게 남긴다. 해외 지명과 가릴 수 없어 함께 적힌다. */
    private void logDropped(List<Job> dropped) {
        List<String> locations = dropped.stream()
                .flatMap(job -> job.locations().stream())
                // 줄바꿈 같은 글자로 로그의 줄이 나뉘지 않게 한다.
                .map(location -> location.replaceAll("[\\s\\p{C}]+", " ").strip())
                .filter(location -> !location.isEmpty())
                .map(location -> location.substring(0, Math.min(location.length(), MAX_LOGGED_LENGTH)))
                .distinct()
                .sorted()
                .toList();
        if (!locations.isEmpty()) {
            log.info(
                    "한국이 아니라고 보고 뺀 근무지 collector={} kinds={} locations=[{}]",
                    key,
                    locations.size(),
                    String.join(" | ", locations.subList(0, Math.min(locations.size(), MAX_LOGGED_LOCATIONS))));
        }
    }

    private CollectedPosting posting(Job job) {
        if (!isOwnLink(job.url())) {
            throw new IllegalStateException("이 회사의 주소가 아님");
        }
        return new CollectedPosting(
                companyName,
                job.title(),
                KoreanLocations.region(job.locations()),
                null,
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
     */
    record Job(
            String title,
            String url,
            boolean korean,
            boolean foreign,
            List<String> locations,
            boolean malformed,
            String deadlineText) {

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
