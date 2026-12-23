package com.back.domain.posting.crawl;

import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** 네트워크 대신 정해 둔 응답을 주는 가짜 사이트. 없는 주소는 404. */
class FakeSite implements PageFetcher {

    final List<String> requested = new ArrayList<>();
    final List<String> userAgents = new ArrayList<>();
    private final Map<String, FetchedPage> pages = new HashMap<>();

    FakeSite() {
        robots("User-agent: *\nDisallow: /private/\n");
    }

    void robots(String rules) {
        put("https://jobs.example/robots.txt", 200, "text/plain", null, rules);
    }

    void html(String url, String body) {
        put(url, 200, "text/html; charset=utf-8", null, body);
    }

    void status(String url, int status) {
        put(url, status, "text/plain", null, "");
    }

    void redirect(String url, String location) {
        put(url, 302, "text/plain", location, "");
    }

    void put(String url, int status, String contentType, String location, String body) {
        pages.put(url, new FetchedPage(status, contentType, location, body.getBytes(StandardCharsets.UTF_8)));
    }

    @Override
    public FetchedPage fetch(URI uri, String userAgent) throws IOException {
        requested.add(uri.toString());
        userAgents.add(userAgent);
        FetchedPage page = pages.get(uri.toString());
        return page != null ? page : new FetchedPage(404, "text/plain", null, new byte[0]);
    }
}
