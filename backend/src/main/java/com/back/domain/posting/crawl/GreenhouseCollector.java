package com.back.domain.posting.crawl;

import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** 그린하우스 공개 채용 API. 한 번에 전부 주고, 본문은 달라고 하지 않으면(content=true) 오지 않는다. */
class GreenhouseCollector extends AtsCollector {

    private static final String HOST = "boards-api.greenhouse.io";

    private final URI list;

    GreenhouseCollector(String board, String companyName, String linkPrefix, ObjectMapper objectMapper) {
        super("greenhouse-" + board, companyName, linkPrefix, HOST, objectMapper);
        this.list = URI.create("https://" + HOST + "/v1/boards/" + board + "/jobs");
    }

    @Override
    public List<PostingTask> list(CrawlSession session) {
        JsonNode body = read(session, list);
        JsonNode items = body.path("jobs");
        if (!items.isArray()) {
            throw unreadable(list);
        }
        List<Job> jobs = new ArrayList<>();
        for (JsonNode item : items) {
            JsonNode location = item.path("location").path("name");
            jobs.add(new Job(
                    text(item.path("title")),
                    text(item.path("absolute_url")),
                    false,
                    false,
                    List.of(placeText(location)),
                    notText(location),
                    text(item.path("application_deadline"))));
        }
        JsonNode total = body.path("meta").path("total");
        // 같은 공고가 두 번 오면 총 개수가 맞아도 빠진 것이 있다.
        long distinct = jobs.stream().map(Job::url).distinct().count();
        return tasks(
                session, jobs, total.isIntegralNumber() && total.asInt() == jobs.size() && distinct == jobs.size());
    }
}
