package com.back.domain.posting.crawl;

import com.back.domain.posting.crawl.CrawlException.Reason;
import java.net.URI;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * NHN 채용 화면(careers.nhn.com)이 부르는 목록, 상세 API. 여러 회사가 섞여 있어 공고마다 적힌 회사 이름으로 저장하고, 약관을 확인한
 * 회사의 공고만 담는다. 목록에 근무지가 없어 지역은 비운다.
 */
@Component
class NhnCollector implements PostingCollector {

    private static final String HOST = "careers.nhn.com";
    private static final String API = "https://" + HOST + "/v1/job-postings";
    private static final String LINK = "https://" + HOST + "/recruits/";
    // 홈페이지 약관을 확인한 회사. 해외 법인은 넣지 않는다
    private static final Set<String> CORPORATIONS = Set.of("NHN", "NHN Cloud", "NHN Enterprise", "NHN Bugs", "NHN AD");
    private static final Pattern NUMBER = Pattern.compile("[0-9]+");
    private static final int PAGE_SIZE = 30;
    // 끝없이 읽지 않게 두는 상한
    private static final int MAX_PAGES = 20;
    // 마감일이 없는 공고에 적는 해
    private static final int NO_DEADLINE_YEAR = 2999;

    private final ObjectMapper objectMapper;

    NhnCollector(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    @Override
    public String key() {
        return "nhn";
    }

    @Override
    public Set<String> hosts() {
        return Set.of(HOST);
    }

    @Override
    public String urlPrefix() {
        return LINK;
    }

    @Override
    public int maxPostings() {
        return MAX_PAGES * PAGE_SIZE;
    }

    @Override
    public boolean readsBody() {
        return true;
    }

    @Override
    public int dailyBodyReads() {
        return 200;
    }

    /** 글이 그림뿐인 공고는 빈 글이 된다. */
    @Override
    public boolean bodyMayBeEmpty() {
        return true;
    }

    @Override
    public List<PostingTask> list(CrawlSession session) {
        List<PostingTask> tasks = new ArrayList<>();
        List<String> listed = new ArrayList<>();
        Set<String> numbers = new HashSet<>();
        int total = -1;
        boolean complete = true;
        for (int page = 0; page < MAX_PAGES; page++) {
            URI uri = URI.create(API + "?intensive-recruiting=&page=" + page + "&size=" + PAGE_SIZE);
            JsonNode body = read(session, uri);
            JsonNode items = body.path("result");
            String size = body.path("paging").path("totalSize").asString("");
            if (!items.isArray() || !NUMBER.matcher(size).matches()) {
                throw unreadable(uri);
            }
            // 읽는 사이에 공고가 늘거나 줄면 쪽이 밀려 빠지는 것이 있다.
            complete &= total < 0 || total == Integer.parseInt(size);
            total = Integer.parseInt(size);
            for (JsonNode item : items) {
                String number = text(item.path("id"));
                String corporation = text(item.path("corporation").path("name"));
                String title = text(item.path("name"));
                String finished = text(item.path("finishYn"));
                String posted = text(item.path("postingYn"));
                if (!NUMBER.matcher(number).matches()
                        || corporation.isEmpty()
                        || title.isEmpty()
                        || !isYesOrNo(finished)
                        || !isYesOrNo(posted)) {
                    complete = false;
                    continue;
                }
                complete &= numbers.add(number);
                if (finished.equals("Y")
                        || posted.equals("N")
                        || HtmlCollector.TALENT_POOL.matcher(title).find()) {
                    continue;
                }
                // 거른 회사의 공고도 목록에 있는 것이라 마감하지 않는다.
                listed.add(LINK + number);
                if (CORPORATIONS.contains(corporation)) {
                    String shown = ContactRemover.removeAddresses(title);
                    if (shown.isEmpty()) {
                        complete = false;
                        continue;
                    }
                    tasks.add(() -> posting(item, number, corporation, shown));
                }
            }
            if (numbers.size() >= total || items.isEmpty()) {
                break;
            }
        }
        if (complete && numbers.size() == total) {
            session.addListed(listed);
        } else {
            tasks.add(() -> {
                throw new IllegalStateException("목록을 다 받지 못함");
            });
        }
        return tasks;
    }

    @Override
    public Optional<String> readBody(CrawlSession session, String url) {
        if (!url.startsWith(LINK)
                || !NUMBER.matcher(url.substring(LINK.length())).matches()) {
            return Optional.empty();
        }
        URI uri = URI.create(API + "/" + url.substring(LINK.length()));
        JsonNode items = read(session, uri).path("result").path("jobPostingContentsItems");
        if (!items.isArray()) {
            throw unreadable(uri);
        }
        // 바닥글(footer)에는 문의처가 적힐 수 있어 읽지 않는다.
        List<String> lines = new ArrayList<>();
        for (JsonNode item : items) {
            lines.add(AtsCollector.plain(text(item.path("title"))));
            String mark = text(item.path("contentsTypeEnum")).equals("LIST") ? "- " : "";
            for (JsonNode content : item.path("contents")) {
                String line = AtsCollector.plain(text(content));
                lines.add(line.isEmpty() ? "" : mark + line);
            }
        }
        lines.removeIf(String::isEmpty);
        return Optional.of(String.join("\n", lines));
    }

    private JsonNode read(CrawlSession session, URI uri) {
        String text = session.get(uri).text();
        try {
            return objectMapper.readTree(text);
        } catch (JacksonException e) {
            throw unreadable(uri);
        }
    }

    private static CrawlException unreadable(URI uri) {
        return new CrawlException(Reason.REQUEST, uri, 200);
    }

    private static String text(JsonNode node) {
        return node.asString("").strip();
    }

    private static boolean isYesOrNo(String value) {
        return value.equals("Y") || value.equals("N");
    }

    private static CollectedPosting posting(JsonNode item, String number, String corporation, String title) {
        // 시간대 없이 한국 시각을 준다.
        String end = text(item.path("postingEndDatetime"));
        LocalDate deadline = end.isEmpty() ? null : LocalDate.parse(end.substring(0, Math.min(10, end.length())));
        if (deadline != null && deadline.getYear() >= NO_DEADLINE_YEAR) {
            deadline = null;
        }
        String career =
                ContactRemover.removeAddresses(text(item.path("careerType").path("name")));
        if (career.equals("무관")) {
            career = "경력 무관";
        }
        return new CollectedPosting(
                corporation, title, null, career.isEmpty() ? null : career, deadline, LINK + number);
    }
}
