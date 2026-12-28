package com.back.domain.posting.crawl;

import java.net.URI;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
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
    private final String single;

    LeverCollector(String site, String companyName, String linkPrefix, ObjectMapper objectMapper) {
        super("lever-" + site, companyName, linkPrefix, HOST, objectMapper);
        this.single = "https://" + HOST + "/v0/postings/" + site + "/";
        this.list = "https://" + HOST + "/v0/postings/" + site + "?mode=json&limit=" + PAGE_SIZE + "&skip=";
    }

    @Override
    public List<PostingTask> list(CrawlSession session) {
        Map<String, Job> jobs = new LinkedHashMap<>();
        boolean complete = false;
        // 번호가 없으면 서로 다른 공고를 가릴 수도, 겹친 것을 볼 수도 없다.
        boolean unnumbered = false;
        // 겹쳐 받은 한 건 말고 같은 번호가 또 오면 그만큼 못 받은 것이 있다.
        boolean repeated = false;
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
            // 두 번째 쪽부터 첫 항목은 앞 쪽에서 이미 받은 것이다.
            for (int i = page > 0 && !shifted ? 1 : 0; i < items.size(); i++) {
                lastId = text(items.get(i).path("id"));
                unnumbered |= lastId.isEmpty();
                repeated |= jobs.put(lastId.isEmpty() ? "?" + jobs.size() : lastId, job(items.get(i))) != null;
            }
            if (shifted || items.size() < PAGE_SIZE) {
                complete = !shifted && !unnumbered && !repeated;
                break;
            }
            skip += PAGE_SIZE - 1;
        }
        return tasks(session, List.copyOf(jobs.values()), complete);
    }

    /** 소개, 항목별 목록(자격 요건 등), 덧붙인 글. */
    @Override
    public Optional<String> readBody(CrawlSession session, String url) {
        String id = postingNumber(url);
        if (!id.matches("[A-Za-z0-9-]+")) {
            return Optional.empty();
        }
        URI uri = URI.create(single + id);
        JsonNode item = read(session, uri);
        if (!id.equals(text(item.path("id"))) || !item.has("descriptionPlain")) {
            throw unreadable(uri);
        }
        StringBuilder body = new StringBuilder(text(item.path("descriptionPlain")));
        for (JsonNode list : item.path("lists")) {
            body.append('\n').append(text(list.path("text")));
            body.append('\n').append(plain(text(list.path("content"))));
        }
        body.append('\n').append(text(item.path("additionalPlain")));
        return Optional.of(body.toString().strip());
    }

    private static Job job(JsonNode item) {
        JsonNode categories = item.path("categories");
        List<String> locations = new ArrayList<>();
        JsonNode first = categories.path("location");
        locations.add(placeText(first));
        boolean malformed = notText(first);
        JsonNode all = categories.path("allLocations");
        malformed |= !all.isArray() && !all.isNull() && !all.isMissingNode();
        for (JsonNode location : all) {
            locations.add(placeText(location));
            malformed |= notText(location);
        }
        // 나라 칸은 비어 있는 공고도 있어서 근무지 글자도 함께 본다.
        JsonNode countryNode = item.path("country");
        malformed |= notText(countryNode);
        String country = placeText(countryNode);
        boolean korean = country.equalsIgnoreCase("KR");
        return new Job(
                text(item.path("text")),
                text(item.path("hostedUrl")),
                korean,
                !korean && !country.isEmpty(),
                locations,
                malformed,
                "");
    }
}
