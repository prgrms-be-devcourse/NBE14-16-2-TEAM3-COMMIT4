package com.back.domain.posting.crawl;

import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** 네트워크 대신 정해 둔 응답을 주는 가짜 사이트. 없는 주소는 404. */
class FakeSite implements PageFetcher {

    private static final Pattern PAGE = Pattern.compile("\"page\":(\\d+)");

    private static final Pattern OFFSET = Pattern.compile("\"offset\":(\\d+)");
    private static final Pattern FACETS = Pattern.compile("\"appliedFacets\":(\\{[^}]*\\})");

    final List<String> requested = new ArrayList<>();
    final List<String> userAgents = new ArrayList<>();
    final List<String> postedBodies = new ArrayList<>();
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

    /** POST 의 답. 같은 주소를 여러 회사가 쓰므로 prefix 머리글과 쪽 번호로 가른다. */
    void post(String url, String prefix, int page, int status, String body) {
        put(url + " " + prefix + " " + page, status, "application/json", null, body);
    }

    /** 워크데이 목록의 답. 건 필터(JSON 글)와 offset 으로 가른다. */
    void search(String url, String facets, int offset, int status, String body) {
        put(url + " " + facets + " " + offset, status, "application/json", null, body);
    }

    public FetchedPage post(URI uri, String userAgent, Map<String, String> headers, String body) throws IOException {
        requested.add(uri.toString());
        userAgents.add(userAgent);
        postedBodies.add(body);
        Matcher page = PAGE.matcher(body);
        String key = uri + " " + headers.get("prefix") + " " + (page.find() ? page.group(1) : "");
        Matcher offset = OFFSET.matcher(body);
        Matcher facets = FACETS.matcher(body);
        if (offset.find() && facets.find()) {
            key = uri + " " + facets.group(1) + " " + offset.group(1);
        }
        FetchedPage answer = pages.get(key);
        return answer != null ? answer : new FetchedPage(404, "text/plain", null, new byte[0]);
    }

    /** 머리글을 붙인 GET. 답은 주소와 prefix 머리글을 띄어 적어 둔다. */
    @Override
    public FetchedPage fetch(URI uri, String userAgent, Map<String, String> headers) throws IOException {
        requested.add(uri.toString());
        userAgents.add(userAgent);
        FetchedPage answer = pages.get(uri + " " + headers.get("prefix"));
        return answer != null ? answer : new FetchedPage(404, "text/plain", null, new byte[0]);
    }

    @Override
    public FetchedPage fetch(URI uri, String userAgent) throws IOException {
        requested.add(uri.toString());
        userAgents.add(userAgent);
        FetchedPage page = pages.get(uri.toString());
        return page != null ? page : new FetchedPage(404, "text/plain", null, new byte[0]);
    }
}
