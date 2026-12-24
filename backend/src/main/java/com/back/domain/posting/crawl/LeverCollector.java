package com.back.domain.posting.crawl;

import java.net.URI;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * 레버 공개 채용 API.
 *
 * <p>응답에 본문이 함께 와서 회사 하나가 1MB 를 넘기도 하므로 받는 크기 상한(2MB) 안에 들게 나눠 받는다. 총 개수를 알려 주지 않아서
 * 다음 쪽은 앞 쪽의 마지막 공고부터 겹쳐 받는다. 겹친 것이 다르면 읽는 사이에 목록이 밀린 것이다.
 */
class LeverCollector extends AtsCollector {

    private static final String HOST = "api.lever.co";
    private static final int PAGE_SIZE = 50;
    // 끝없이 읽지 않게 두는 상한
    private static final int MAX_PAGES = 40;

    private final String list;

    LeverCollector(String site, String companyName, String linkPrefix, ObjectMapper objectMapper) {
        super("lever-" + site, companyName, linkPrefix, HOST, objectMapper);
        this.list = "https://" + HOST + "/v0/postings/" + site + "?mode=json&limit=" + PAGE_SIZE + "&skip=";
    }

    @Override
    public List<PostingTask> list(CrawlSession session) {
        Map<String, Job> jobs = new LinkedHashMap<>();
        boolean complete = false;
        // 번호가 없으면 서로 다른 공고를 가릴 수도, 겹친 것을 볼 수도 없다.
        boolean unnumbered = false;
        String lastId = null;
        int skip = 0;
        for (int page = 0; page < MAX_PAGES; page++) {
            URI uri = URI.create(list + skip);
            JsonNode items = read(session, uri);
            if (!items.isArray()) {
                throw unreadable(uri);
            }
            boolean shifted =
                    lastId != null && !lastId.equals(text(items.path(0).path("id")));
            for (JsonNode item : items) {
                lastId = text(item.path("id"));
                unnumbered |= lastId.isEmpty();
                jobs.put(lastId.isEmpty() ? "?" + jobs.size() : lastId, job(item));
            }
            if (shifted || items.size() < PAGE_SIZE) {
                complete = !shifted && !unnumbered;
                break;
            }
            skip += PAGE_SIZE - 1;
        }
        return tasks(List.copyOf(jobs.values()), complete);
    }

    private static Job job(JsonNode item) {
        JsonNode categories = item.path("categories");
        List<String> locations = new ArrayList<>();
        locations.add(text(categories.path("location")));
        categories.path("allLocations").forEach(location -> locations.add(text(location)));
        // 나라 칸은 비어 있는 공고도 있어서 근무지 글자도 함께 본다.
        return new Job(
                text(item.path("text")),
                text(item.path("hostedUrl")),
                text(item.path("country")).equalsIgnoreCase("KR"),
                locations,
                "");
    }
}
