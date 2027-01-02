package com.back.domain.posting.crawl;

import com.back.domain.posting.crawl.CrawlException.Reason;
import com.back.domain.reference.entity.JobCategory;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * 서울특별시교육청 서울교육일자리포털 채용 공고 API(공공데이터포털 15178506). 접수 중인 공고만 온다.
 *
 * <p>본문(descriptionHtml), 담당업무, 주소, 서류, 첨부파일은 읽지 않고 버린다. 원문 사이트는 robots.txt 가 막아 열지 않고 링크만 저장한다.
 */
@Component
class SeoulEducationJobsCollector implements PostingCollector {

    private static final String HOST = "apis.data.go.kr";
    private static final String LIST = "https://" + HOST + "/7011321/SeoulEducationJobPortal/getJobInfo";
    // 원문 링크 앞부분. 바꾸면 프론트 source-link.ts 도 같이 바꾼다.
    private static final String DETAIL = "https://work.sen.go.kr/work/search/recInfo/BD_selectRecDetail.do?q_rcrtSn=";
    // 한 쪽에 받을 수 있는 가장 큰 수. 100건이 140KB 쯤이라 응답 크기 상한(2MB)에 여유가 있다(2026-12 확인).
    private static final int PAGE_SIZE = 100;
    // 접수 중인 공고는 500건 안쪽이다(2026-12 확인). 교원 채용철을 생각해 넉넉히 잡는다.
    private static final int MAX_POSTINGS = 3000;
    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");
    private static final Set<String> TEACHERS = Set.of("정규교원", "계약제교원");
    private static final String OPEN = "진행중";
    // 응답 코드 가운데 하루 호출 한도를 넘었다는 뜻
    private static final int LIMIT_EXCEEDED = 22;
    // 키나 한도 문제는 게이트웨이가 상태 200 의 XML 로 답한다.
    private static final Pattern GATEWAY_CODE = Pattern.compile("<returnReasonCode>\\s*(\\d{1,3})\\s*<");

    private final String serviceKey;
    private final ObjectMapper objectMapper;

    SeoulEducationJobsCollector(
            @Value("${app.crawl.public-jobs.service-key:}") String serviceKey, ObjectMapper objectMapper) {
        this.serviceKey = serviceKey.strip();
        this.objectMapper = objectMapper;
    }

    @Override
    public String key() {
        return "seoul-edu-jobs";
    }

    @Override
    public boolean ready() {
        return !serviceKey.isEmpty();
    }

    @Override
    public Set<String> hosts() {
        return Set.of(HOST);
    }

    @Override
    public Set<String> apiHosts() {
        return hosts();
    }

    @Override
    public String urlPrefix() {
        return DETAIL;
    }

    @Override
    public int maxPostings() {
        return MAX_POSTINGS;
    }

    @Override
    public List<PostingTask> list(CrawlSession session) {
        Map<String, Item> items = new LinkedHashMap<>();
        // 같은 번호에 다른 값이 온 것. 어느 쪽이 맞는지 몰라 저장하지 않는다.
        Set<String> conflicting = new HashSet<>();
        int total = 0;
        int received = 0;
        boolean totalChanged = false;
        boolean duplicated = false;
        for (int page = 1; page <= MAX_POSTINGS / PAGE_SIZE; page++) {
            JsonNode body = read(session, page);
            int pageTotal = body.path("totalCount").asInt();
            if (page == 1) {
                total = pageTotal;
            }
            totalChanged |= pageTotal != total;
            JsonNode result = body.path("items").path("item");
            // 한 건이면 배열이 아닐 수 있다.
            Iterable<JsonNode> nodes = result.isObject() ? List.of(result) : result;
            int before = received;
            for (JsonNode node : nodes) {
                received++;
                Item item = Item.of(node);
                String number = item.number().isEmpty() ? "?" + received : item.number();
                Item previous = items.putIfAbsent(number, item);
                if (previous != null) {
                    duplicated = true;
                    if (!previous.equals(item)) {
                        conflicting.add(number);
                    }
                }
            }
            if (received == before || received >= total) {
                break;
            }
        }
        items.keySet().removeAll(conflicting);
        List<PostingTask> tasks = new ArrayList<>(
                items.values().stream().<PostingTask>map(item -> item::posting).toList());
        if (totalChanged || duplicated || received != total) {
            // 다 받았는지 알 수 없다. 받은 것은 저장하되 실패 하나를 남겨 사라진 공고를 판단하지 않게 한다.
            tasks.add(() -> {
                throw new IllegalStateException("목록이 총 개수와 다르거나 같은 번호가 두 번 옴");
            });
        }
        return tasks;
    }

    /** 성공했고 총 개수가 0 이상의 정수인 응답의 본문. 아니면 이번 회차를 멈춘다. 예외에 응답 글은 넣지 않는다. */
    private JsonNode read(CrawlSession session, int page) {
        // 마감이 가까운 순서가 수정 순서보다 읽는 사이에 덜 밀린다.
        URI uri = URI.create(LIST + "?serviceKey=" + URLEncoder.encode(serviceKey, StandardCharsets.UTF_8)
                + "&sort=deadline&numOfRows=" + PAGE_SIZE + "&pageNo=" + page);
        String text = session.get(uri).text();
        JsonNode response;
        try {
            response = objectMapper.readTree(text).path("response");
        } catch (JacksonException e) {
            Matcher matcher = GATEWAY_CODE.matcher(text);
            int code = matcher.find() ? Integer.parseInt(matcher.group(1)) : 200;
            throw new CrawlException(code == LIMIT_EXCEEDED ? Reason.BLOCKED : Reason.REQUEST, uri, code);
        }
        JsonNode body = response.path("body");
        JsonNode total = body.path("totalCount");
        if (!"00".equals(response.path("header").path("resultCode").asString(""))
                || !total.isIntegralNumber()
                || !total.canConvertToInt()
                || total.asInt() < 0) {
            throw new CrawlException(Reason.REQUEST, uri);
        }
        return body;
    }

    /** 응답 항목 가운데 저장에 쓰는 값만. 나머지 글은 여기서 버려진다. */
    private record Item(
            String number,
            String institution,
            String title,
            String area,
            String deadline,
            String status,
            String link,
            List<String> categories) {

        static Item of(JsonNode node) {
            List<String> categories = new ArrayList<>();
            for (JsonNode category : node.path("jobCategories")) {
                // "계약제교원 ＞ 기간제교원 ＞ ..." 의 맨 앞 분류
                categories.add(text(category, "categoryName").split("＞")[0].strip());
            }
            return new Item(
                    text(node, "rcrtSn"),
                    text(node, "institutionName"),
                    text(node, "title"),
                    text(node, "areaName"),
                    text(node, "receiptEndAt"),
                    text(node, "statusName"),
                    text(node, "detailPath"),
                    List.copyOf(categories));
        }

        private static String text(JsonNode node, String name) {
            return node.path(name).asString("").strip();
        }

        CollectedPosting posting() {
            // 링크는 번호로 만든 것만 쓴다. 응답의 링크가 다르면 화면 주소가 바뀐 것이다.
            if (!number.matches("\\d+") || !link.equals(DETAIL + number)) {
                throw new IllegalStateException("번호나 링크를 읽지 못함");
            }
            // 접수 중이 아닌 값을 본 적이 없어, 모르는 상태는 담지도 마감하지도 않는다. 마감일이 지난 공고는 따로 닫힌다.
            if (!status.equals(OPEN)) {
                throw new IllegalStateException("모르는 상태");
            }
            if (institution.isEmpty()) {
                throw new IllegalStateException("기관명 없음");
            }
            // 기관명은 회사 이름이 된다. 연락처가 섞였으면 고쳐 쓰지 않고 담지 않는다.
            if (ContactRemover.containsContact(institution)) {
                throw new IllegalStateException("기관명에 연락처가 있음");
            }
            // 제목은 학교가 직접 쓰는 글이라 담당자 정보가 있으면 지운다.
            String cleaned = ContactRemover.containsContact(title)
                    ? ContactRemover.remove(title).strip()
                    : title;
            if (!ContactRemover.hasText(cleaned)) {
                throw new IllegalStateException("제목 없음");
            }
            return new CollectedPosting(
                    institution,
                    cleaned,
                    // 서울시교육청 공고라 근무 지역구가 오면 서울이다.
                    area.endsWith("구") ? "서울" : null,
                    null,
                    OffsetDateTime.parse(deadline).atZoneSameInstant(SEOUL).toLocalDate(),
                    DETAIL + number,
                    !categories.isEmpty() && TEACHERS.containsAll(categories) ? JobCategory.EDUCATION : null);
        }
    }
}
