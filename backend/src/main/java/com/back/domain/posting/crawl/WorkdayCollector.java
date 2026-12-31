package com.back.domain.posting.crawl;

import java.net.URI;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * 워크데이 채용 화면(회사.wdN.myworkdayjobs.com/사이트)이 부르는 목록 API. 필터의 이름과 값이 회사마다 달라, 걸지 않고 한 번 불러
 * 한국 값(나라 필터, 없으면 한국 도시들)을 찾은 뒤 그 필터를 걸어 읽는다. 도시로 읽는데 일부 근무지 필터에도 한국이 있으면 둘 다 읽어 합친다.
 *
 * <p>목록에는 마감일과 경력 칸이 없어 비우고, 근무지가 여럿이면("3 Locations") 지역을 비운다. 상세는 원문을 읽을 때만 부른다.
 */
class WorkdayCollector extends AtsCollector {

    /** 원문 링크 앞부분의 모양. 회사(tenant)와 사이트 이름을 여기서 읽는다. */
    static final Pattern LINK_PREFIX =
            Pattern.compile("https://(([a-z0-9-]+)\\.wd\\d+\\.myworkdayjobs\\.com)/([^/?#]+)/job/");

    private static final String PATH = "/job/";
    // 한 번에 줄 수 있는 가장 큰 값
    private static final int PAGE_SIZE = 20;
    // 끝없이 읽지 않게 두는 상한
    private static final int MAX_PAGES = 50;
    // 나라 이름과 온전히 같은 값만. 근무지("Suwon, South Korea")나 북한은 고르지 않는다.
    private static final Pattern KOREA_NAME = Pattern.compile(
            "south korea|republic of korea|korea(, (republic of|south)| \\((south|republic of)\\))?|대한민국|한국",
            Pattern.CASE_INSENSITIVE);
    // 나라 필터나 일부 근무지 필터에 이 말이 있는데 위에서 못 고른 값은 모르는 한국 표기일 수 있다. 북한 표기는 뺀다.
    private static final Pattern KOREA_WORD = Pattern.compile("korea|한국|대한민국", Pattern.CASE_INSENSITIVE);
    private static final Pattern NORTH_WORD =
            Pattern.compile("\\bnorth\\b|democratic people", Pattern.CASE_INSENSITIVE);
    private static final Pattern SPACES = Pattern.compile("[\\p{Z}\\s]+");
    // 모든 근무지를 나라로 담는 필터. 여기에 한국이 없으면 한국 공고가 없는 것이다.
    private static final List<String> COUNTRY_FACETS = List.of("locationCountry", "Country");
    // 일부 근무지만 담는 필터(도시 필터와 함께 읽는다)와 도시 필터. 여기에 한국이 안 보여도 한국 공고가 없다고 할 수 없다.
    private static final String PART_FACET = "locationHierarchy1";
    private static final String CITY_FACET = "locations";

    private final String api;
    private final ObjectMapper objectMapper;

    WorkdayCollector(String name, String companyName, String linkPrefix, ObjectMapper objectMapper) {
        this(name, companyName, match(linkPrefix), objectMapper);
    }

    private WorkdayCollector(String name, String companyName, Matcher prefix, ObjectMapper objectMapper) {
        super("workday-" + name, companyName, prefix.group(), prefix.group(1), objectMapper);
        this.api = "https://" + prefix.group(1) + "/wday/cxs/" + prefix.group(2) + "/" + prefix.group(3);
        this.objectMapper = objectMapper;
    }

    private static Matcher match(String linkPrefix) {
        Matcher matcher = LINK_PREFIX.matcher(linkPrefix == null ? "" : linkPrefix);
        if (!matcher.matches()) {
            throw new IllegalArgumentException("워크데이의 link-prefix 는 https://회사.wdN.myworkdayjobs.com/사이트/job/ 모양이어야 함");
        }
        return matcher;
    }

    @Override
    public List<PostingTask> list(CrawlSession session) {
        URI uri = URI.create(api + "/jobs");
        JsonNode all = search(session, uri, Map.of(), 0);
        JsonNode total = all.path("total");
        JsonNode facets = all.path("facets");
        if (!total.isInt() || !facets.isArray()) {
            throw unreadable(uri);
        }
        Map<String, List<JsonNode>> values = new LinkedHashMap<>();
        collect(facets, values);
        boolean countryFacet = COUNTRY_FACETS.stream().anyMatch(values::containsKey);
        Filter korea = korea(values);
        // 판단에 쓰는 필터에 이름 없는 값이 있으면 그것이 한국일 수 있어 마감하지 않는다.
        List<String> deciding = new ArrayList<>(countryFacet ? COUNTRY_FACETS : List.of(PART_FACET, CITY_FACET));
        if (korea != null) {
            deciding.add(korea.facet());
        }
        boolean broken = deciding.stream()
                .flatMap(facet -> values.getOrDefault(facet, List.of()).stream())
                .anyMatch(value -> name(value).isEmpty());
        broken |= Stream.concat(COUNTRY_FACETS.stream(), Stream.of(PART_FACET))
                .flatMap(facet -> values.getOrDefault(facet, List.of()).stream())
                .anyMatch(value -> unknownKorea(name(value)));
        // 도시 표에 없는 근무지나 표기가 있어, 일부 근무지 필터와 도시 필터는 서로 다른 공고를 담을 수 있다.
        Filter part =
                filter(PART_FACET, values, name -> KOREA_NAME.matcher(name).matches());
        if (korea != null) {
            List<Filter> filters =
                    korea.facet().equals(CITY_FACET) && part != null ? List.of(part, korea) : List.of(korea);
            if (!filters.stream().allMatch(Filter::usable)) {
                throw unreadable(uri);
            }
            return koreanPostings(session, uri, filters, total.asInt(), !broken);
        }
        if (total.asInt() == 0) {
            return List.of();
        }
        // 도시 표기가 바뀐 것과 공고가 없어진 것을 가를 수 없다. 실패로 남겨 사람이 보게 한다.
        if (!countryFacet || broken || part != null) {
            throw unreadable(uri);
        }
        return withoutKorea(session, uri, all);
    }

    /** 나라 필터에 한국이 없으면 받은 해외 공고를 목록으로 적어, 사라진 한국 공고를 마감하게 한다. */
    private List<PostingTask> withoutKorea(CrawlSession session, URI uri, JsonNode all) {
        List<Job> foreign = new ArrayList<>();
        for (JsonNode item : all.path("jobPostings")) {
            foreign.add(new Job(text(item.path("title")), link(uri, item), false, true, List.of(), false, ""));
        }
        return tasks(session, foreign, true);
    }

    private List<PostingTask> koreanPostings(
            CrawlSession session, URI uri, List<Filter> filters, int allTotal, boolean closable) {
        Map<String, Job> jobs = new LinkedHashMap<>();
        boolean complete = closable;
        for (Filter filter : filters) {
            complete &= readAll(session, uri, filter, allTotal, jobs);
        }
        List<Job> hiring =
                jobs.values().stream().filter(job -> !isTalentPool(job.title())).toList();
        return tasks(session, hiring, complete);
    }

    /** 필터 하나의 공고를 링크로 모은다. 빠짐없이 받았으면 true. */
    private boolean readAll(CrawlSession session, URI uri, Filter filter, int allTotal, Map<String, Job> jobs) {
        Set<String> urls = new HashSet<>();
        int total = 0;
        int received = 0;
        boolean repeated = false;
        for (int page = 0; page < MAX_PAGES; page++) {
            JsonNode body = search(session, uri, Map.of(filter.facet(), filter.ids()), page * PAGE_SIZE);
            if (page == 0) {
                // 둘째 쪽부터는 총수를 0 으로 줘서 첫 쪽의 것만 쓴다.
                JsonNode count = body.path("total");
                if (!count.isInt()) {
                    throw unreadable(uri);
                }
                total = count.asInt();
                // 필터가 안 먹거나 다르게 먹으면 해외 공고가 저장되거나 남은 공고가 마감된다.
                if (!filter.matches(total, allTotal)) {
                    throw unreadable(uri);
                }
            }
            JsonNode items = body.path("jobPostings");
            for (JsonNode item : items) {
                received++;
                String url = link(uri, item);
                String title = text(item.path("title"));
                JsonNode location = item.path("locationsText");
                repeated |= !urls.add(url);
                jobs.put(url, new Job(title, url, true, false, List.of(placeText(location)), false, ""));
            }
            if (received >= total || items.isEmpty()) {
                break;
            }
        }
        return !repeated && received == total;
    }

    private JsonNode search(CrawlSession session, URI uri, Map<String, List<String>> appliedFacets, int offset) {
        Map<String, Object> request = new LinkedHashMap<>();
        request.put("appliedFacets", appliedFacets);
        request.put("limit", PAGE_SIZE);
        request.put("offset", offset);
        request.put("searchText", "");
        JsonNode body = read(
                uri,
                session.post(uri, Map.of(), objectMapper.writeValueAsString(request))
                        .text());
        if (!body.path("jobPostings").isArray()) {
            throw unreadable(uri);
        }
        return body;
    }

    private String link(URI uri, JsonNode item) {
        String path = text(item.path("externalPath"));
        if (!path.startsWith(PATH) || path.length() == PATH.length()) {
            throw unreadable(uri);
        }
        return urlPrefix() + path.substring(PATH.length());
    }

    /** 고른 필터 하나. 값마다 ID 와 공고 수가 있다. */
    private record Filter(String facet, List<JsonNode> values) {

        List<String> ids() {
            return values.stream().map(value -> text(value.path("id"))).toList();
        }

        boolean usable() {
            return values.stream()
                    .allMatch(value -> !text(value.path("id")).isEmpty()
                            && value.path("count").isInt()
                            && value.path("count").asInt() > 0);
        }

        /**
         * 필터를 건 총수가 값들의 건수와 맞는지. 값이 여럿이면 근무지가 여럿인 공고를 겹쳐 세므로 가장 큰 건수와 합계 사이면 되고,
         * 전체 총수와 같으면 필터가 먹었는지 알 수 없다.
         */
        boolean matches(int total, int allTotal) {
            int max = values.stream()
                    .mapToInt(value -> value.path("count").asInt())
                    .max()
                    .orElse(0);
            int sum = values.stream()
                    .mapToInt(value -> value.path("count").asInt())
                    .sum();
            return values.size() == 1 ? total == sum : total >= max && total <= sum && total < allTotal;
        }
    }

    /** 값의 이름. 특수 공백은 보통 공백으로 바꾼다. 비었거나 글자가 아니면 빈 글자. */
    private static String name(JsonNode value) {
        return SPACES.matcher(placeText(value.path("descriptor")))
                .replaceAll(" ")
                .strip();
    }

    private static boolean unknownKorea(String name) {
        return KOREA_WORD.matcher(name).find()
                && !NORTH_WORD.matcher(name).find()
                && !KOREA_NAME.matcher(name).matches();
    }

    /** 필터는 묶음 안에 묶음이 있는 모양이다. 값을 바로 감싼 묶음의 이름이 필터 이름이다. */
    private static void collect(JsonNode facets, Map<String, List<JsonNode>> values) {
        for (JsonNode facet : facets) {
            for (JsonNode value : facet.path("values")) {
                if (!value.has("values")) {
                    values.computeIfAbsent(text(facet.path("facetParameter")), name -> new ArrayList<>())
                            .add(value);
                }
            }
            collect(facet.path("values"), values);
        }
    }

    /** 나라 필터, 도시 순서로 한국 값을 찾는다. */
    private static Filter korea(Map<String, List<JsonNode>> values) {
        Predicate<String> country = name -> KOREA_NAME.matcher(name).matches();
        for (String facet : COUNTRY_FACETS) {
            Filter found = filter(facet, values, country);
            if (found != null) {
                return found;
            }
        }
        return filter(CITY_FACET, values, name -> KoreanLocations.isKorean(List.of(name)));
    }

    private static Filter filter(String facet, Map<String, List<JsonNode>> values, Predicate<String> korean) {
        List<JsonNode> found = values.getOrDefault(facet, List.of()).stream()
                .filter(value -> korean.test(name(value)))
                .toList();
        return found.isEmpty() ? null : new Filter(facet, found);
    }

    @Override
    public Optional<String> readBody(CrawlSession session, String url) {
        String path = postingNumber(url);
        if (path.isEmpty() || path.contains("..") || path.contains("?") || path.contains("#")) {
            return Optional.empty();
        }
        URI uri = URI.create(api + PATH + path);
        JsonNode description = read(session, uri).path("jobPostingInfo").path("jobDescription");
        if (!description.isString()) {
            throw unreadable(uri);
        }
        return Optional.of(plain(text(description)));
    }
}
