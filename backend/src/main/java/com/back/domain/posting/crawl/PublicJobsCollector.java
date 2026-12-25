package com.back.domain.posting.crawl;

import com.back.domain.posting.crawl.CrawlException.Reason;
import com.back.domain.reference.entity.Education;
import com.back.domain.reference.entity.JobCategory;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * 재정경제부 공공기관 채용정보 API(공공데이터포털 15125273)의 진행 중 공고. 수집은 목록만 부른다.
 *
 * <p>응답에 든 자격, 우대, 전형 글과 담당자 정보는 수집할 때 읽지 않고 버린다. 자격, 우대 글은 요건을 정리할 때만 상세를 불러 읽고
 * 저장하지 않는다. 예외에도 응답 글을 넣지 않는다.
 */
@Component
class PublicJobsCollector implements PostingCollector {

    private static final String HOST = "apis.data.go.kr";
    private static final String LIST = "https://" + HOST + "/1051000/recruitment/list";
    private static final String DETAIL = "https://" + HOST + "/1051000/recruitment/detail";
    // 개발계정 하루 1,000번 가운데 목록 읽기(한 번에 40번쯤)가 쓸 몫을 남긴다.
    private static final int DAILY_DETAILS = 500;
    // 글이 긴 항목이 많아도 받는 응답 크기 상한(2MB)을 넘지 않게 작게 나눈다.
    private static final int PAGE_SIZE = 50;
    // 한 달에 올라오는 공고가 2,000건 안쪽이다(2026-12 확인).
    private static final int MAX_POSTINGS = 3000;
    // 응답 코드 가운데 하루 호출 한도를 넘었다는 뜻
    private static final int LIMIT_EXCEEDED = 22;
    // 키나 한도 문제는 resultType 과 상관없이 게이트웨이가 상태 200 의 XML 로 답한다.
    private static final Pattern GATEWAY_CODE = Pattern.compile("<returnReasonCode>\\s*(\\d{1,3})\\s*<");
    // 우리 직무 하나로 분명히 옮겨지는 NCS 분류만 적는다.
    private static final Map<String, JobCategory> CATEGORIES = Map.of(
            "보건.의료", JobCategory.HEALTHCARE,
            "건설", JobCategory.CONSTRUCTION,
            "금융.보험", JobCategory.FINANCE,
            "영업판매", JobCategory.SALES,
            "운전.운송", JobCategory.LOGISTICS,
            "사회복지.종교", JobCategory.PUBLIC_WELFARE,
            "이용.숙박.여행.오락.스포츠", JobCategory.PERSONAL_SERVICE,
            "음식서비스", JobCategory.PERSONAL_SERVICE);

    private static final Map<String, Education> EDUCATIONS = Map.of(
            "고졸", Education.HIGH,
            "대졸(2", Education.ASSOCIATE,
            "대졸(4", Education.BACHELOR,
            "석사", Education.MASTER,
            "박사", Education.DOCTOR);

    private final String serviceKey;
    private final ObjectMapper objectMapper;

    PublicJobsCollector(@Value("${app.crawl.public-jobs.service-key:}") String serviceKey, ObjectMapper objectMapper) {
        this.serviceKey = serviceKey.strip();
        this.objectMapper = objectMapper;
    }

    @Override
    public String key() {
        return "public-jobs";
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
        return PUBLIC_JOBS_PREFIX;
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
        return DAILY_DETAILS;
    }

    @Override
    public boolean bodyMayBeEmpty() {
        return true;
    }

    /** 지원 자격, 우대 내용, 우대 조건. 지원 자격이 비어 있으면 빈 글이다. */
    @Override
    public Optional<String> readBody(CrawlSession session, String url) {
        String number = url.substring(PUBLIC_JOBS_PREFIX.length());
        if (!number.matches("\\d+")) {
            return Optional.empty();
        }
        URI uri = uri(DETAIL, "&sn=" + number);
        JsonNode result = answer(session, uri).path("result");
        JsonNode item = result.isArray() ? result.path(0) : result;
        // 다른 공고의 답이거나 모양이 다르면 '자격 글이 비었다'고 보지 않는다.
        if (!number.equals(item.path("recrutPblntSn").asString("")) || !item.has("aplyQlfcCn")) {
            throw new IllegalStateException("상세 응답의 모양이 다름");
        }
        // 칸마다 연락처를 지운다. 남은 지원 자격이 없으면 요건을 정리할 것이 없다.
        String required = ContactRemover.remove(Item.text(item, "aplyQlfcCn"));
        if (!ContactRemover.hasText(required)) {
            return Optional.of("");
        }
        StringBuilder body = new StringBuilder("지원 자격:\n").append(required);
        append(body, "우대 내용", ContactRemover.remove(Item.text(item, "prefCn")));
        append(body, "우대 조건", ContactRemover.remove(Item.text(item, "prefCondCn")));
        return Optional.of(body.toString());
    }

    private static void append(StringBuilder body, String label, String text) {
        if (ContactRemover.hasText(text)) {
            body.append('\n').append(label).append(":\n").append(text);
        }
    }

    @Override
    public List<PostingTask> list(CrawlSession session) {
        // 읽는 사이에 목록이 밀리면 같은 공고가 두 번 올 수 있어 일련번호로 모은다. 번호가 없는 것은 따로 실패하게 둔다.
        Map<String, Item> items = new LinkedHashMap<>();
        // 첫 쪽의 총 개수. 읽는 사이에 달라지면 목록이 밀려 빠진 공고가 있을 수 있다.
        int total = 0;
        boolean totalChanged = false;
        for (int page = 1; page <= MAX_POSTINGS / PAGE_SIZE + 1; page++) {
            JsonNode body = read(session, page);
            int pageTotal = body.path("totalCount").asInt();
            if (page == 1) {
                total = pageTotal;
            }
            totalChanged |= pageTotal != total;
            JsonNode result = body.path("result");
            for (JsonNode node : result) {
                Item item = Item.of(node);
                items.put(item.number().isEmpty() ? "?" + items.size() : item.number(), item);
            }
            if (result.isEmpty() || items.size() >= total) {
                break;
            }
        }
        List<PostingTask> tasks = new ArrayList<>(
                items.values().stream().<PostingTask>map(item -> item::posting).toList());
        if (totalChanged || items.size() != total) {
            // 다 받았는지 알 수 없다. 받은 것은 저장하되 실패 하나를 남겨 사라진 공고를 판단하지 않게 한다.
            tasks.add(() -> {
                throw new IllegalStateException("목록이 총 개수와 다름");
            });
        }
        return tasks;
    }

    private URI uri(String address, String query) {
        return URI.create(address + "?serviceKey=" + URLEncoder.encode(serviceKey, StandardCharsets.UTF_8)
                + "&resultType=json" + query);
    }

    /** 성공했고 총 개수가 0 이상의 정수인 응답만 돌려준다. 아니면 이번 회차를 멈춘다. */
    private JsonNode read(CrawlSession session, int page) {
        URI uri = uri(LIST, "&ongoingYn=Y&numOfRows=" + PAGE_SIZE + "&pageNo=" + page);
        JsonNode body = answer(session, uri);
        JsonNode total = body.path("totalCount");
        if (!total.isIntegralNumber() || !total.canConvertToInt() || total.asInt() < 0) {
            throw failure(uri, body.path("resultCode").asInt(-1));
        }
        return body;
    }

    /** 성공한 응답만 돌려준다. */
    private JsonNode answer(CrawlSession session, URI uri) {
        String text = session.get(uri).text();
        JsonNode body;
        try {
            body = objectMapper.readTree(text);
        } catch (JacksonException e) {
            Matcher matcher = GATEWAY_CODE.matcher(text);
            throw failure(uri, matcher.find() ? Integer.parseInt(matcher.group(1)) : 200);
        }
        int code = body.path("resultCode").asInt(-1);
        // 명세에는 0(정상)과 200(성공)이 함께 적혀 있다.
        if (code != 200 && code != 0) {
            throw failure(uri, code);
        }
        return body;
    }

    private static CrawlException failure(URI uri, int code) {
        return new CrawlException(code == LIMIT_EXCEEDED ? Reason.BLOCKED : Reason.REQUEST, uri, code);
    }

    /** 응답 항목 가운데 저장에 쓰는 값만. 나머지 글은 여기서 버려진다. */
    private record Item(
            String number,
            String companyName,
            String title,
            String regions,
            String experience,
            String deadline,
            String categories,
            String educations) {

        static Item of(JsonNode node) {
            return new Item(
                    text(node, "recrutPblntSn"),
                    text(node, "instNm"),
                    text(node, "recrutPbancTtl"),
                    text(node, "workRgnNmLst"),
                    text(node, "recrutSeNm"),
                    text(node, "pbancEndYmd"),
                    text(node, "ncsCdNmLst"),
                    text(node, "acbgCondNmLst"));
        }

        private static String text(JsonNode node, String name) {
            return node.path(name).asString("").strip();
        }

        CollectedPosting posting() {
            if (!number.matches("\\d+")) {
                throw new IllegalStateException("일련번호 없음");
            }
            return new CollectedPosting(
                    companyName,
                    title,
                    region(),
                    experience,
                    deadline.isEmpty() ? null : LocalDate.parse(deadline, DateTimeFormatter.BASIC_ISO_DATE),
                    PUBLIC_JOBS_PREFIX + number,
                    category(),
                    education());
        }

        /** 우리 표의 지역 하나로 모일 때만. 광주와 전남은 한 지역이다. */
        private String region() {
            List<String> names = split(regions).stream()
                    .map(name -> name.equals("광주") || name.equals("전남") ? "전남광주" : name)
                    .distinct()
                    .toList();
            return names.size() == 1 ? names.getFirst() : null;
        }

        /** 모든 분류가 같은 직무를 가리킬 때만. */
        private JobCategory category() {
            // 표에 없는 분류는 null 로 남아, 섞여 있으면 둘 이상이 된다.
            List<JobCategory> found =
                    split(categories).stream().map(CATEGORIES::get).distinct().toList();
            return found.size() == 1 ? found.get(0) : null;
        }

        /** 가장 낮은 학력. 학력무관이거나 처음 보는 값이 섞여 무엇이 가장 낮은지 모르면 null. */
        private Education education() {
            List<Optional<Education>> found =
                    split(educations).stream().map(Item::level).toList();
            if (found.isEmpty() || found.stream().anyMatch(Optional::isEmpty)) {
                return null;
            }
            return found.stream()
                    .map(Optional::get)
                    .min(Comparator.naturalOrder())
                    .get();
        }

        // 값의 정확한 모양은 실제 응답으로 확인하지 못해 앞부분만 본다.
        private static Optional<Education> level(String label) {
            return EDUCATIONS.entrySet().stream()
                    .filter(entry -> label.startsWith(entry.getKey()))
                    .map(Map.Entry::getValue)
                    .findFirst();
        }

        private static List<String> split(String list) {
            return Arrays.stream(list.split(","))
                    .map(String::strip)
                    .filter(value -> !value.isEmpty())
                    .toList();
        }
    }
}
