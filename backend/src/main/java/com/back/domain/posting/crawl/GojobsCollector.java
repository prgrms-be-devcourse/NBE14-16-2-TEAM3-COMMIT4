package com.back.domain.posting.crawl;

import com.back.domain.posting.crawl.CrawlException.Reason;
import com.back.domain.posting.entity.JobPosting;
import com.back.domain.posting.repository.JobPostingRepository;
import com.back.domain.reference.entity.Region;
import com.back.domain.reference.repository.RegionRepository;
import java.net.URI;
import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.springframework.stereotype.Component;

/**
 * 인사혁신처 나라일터의 접수 중인 모집 공고. 화면을 읽는다.
 *
 * <p>목록에서 기관명, 제목, 마감일, 원문 링크를, 상세에서 근무지역만 읽는다. 본문, 첨부파일, 담당자 정보는 읽지 않고, 예외에도 화면의
 * 글을 넣지 않는다.
 */
@Component
class GojobsCollector implements PostingCollector {

    private static final String HOST = "www.gojobs.go.kr";
    private static final String DETAIL = "https://" + HOST + "/apmView.do?empmnsn=";
    // searchSdate 를 붙이면 접수 마감이 그날 이후인 공고와 상시채용만 나온다. searchEdate 를 붙이면 상시채용이 빠진다.
    private static final String LIST = "https://" + HOST + "/apmList.do?menuNo=401&selMenuNo=400&searchSdate=";
    private static final String OPEN_ENDED = "상시채용";
    // 접수 중인 목록은 80쪽 안팎이다(2026-12 확인).
    private static final int MAX_PAGES = 300;
    private static final int PAGE_SIZE = 10;
    private static final Pattern VIEW = Pattern.compile("fn_apmView\\('(\\w+)',\\s*'(\\d+)'\\)");
    // 이 종류는 상세 주소가 apmView.do 가 아니라서 원문 링크를 만들 수 없다.
    private static final Set<String> OTHER_KINDS = Set.of("060", "INJAE");
    // 모집이 아닌 알림. "시행계획 공고"는 모집이라 계획만으로는 거르지 않는다.
    // "일정"이나 "장소"만으로는 모집 공고도 걸려서, 시험 일시와 장소를 알리며 끝나는 제목만 더 거른다.
    private static final Pattern NOTICE = Pattern.compile("합격|취소|(전형|면접|시험)\\s*결과|면접\\s*(시험|전형)?\\s*(일정|계획)"
            + "|(필기|실기|면접)(시험|전형)?\\s*(일시|시간)\\s*(및|·|ㆍ|,)\\s*장소\\s*(변경\\s*)?(공고|안내|알림)$");

    private static final Pattern PAGE_LINK = Pattern.compile("fn_egov_link_page\\((\\d+)\\)");
    private static final Pattern DATE = Pattern.compile("\\d{4}-\\d{2}-\\d{2}");

    private static final Pattern ADDRESS = Pattern.compile("[가-힣0-9]+( +[가-힣0-9]+)*");
    private static final Set<String> MORE = Set.of("및", "또는", "외");
    // 시·도를 적는 낱말. "광주시"(경기)와 "제주시"(제주)는 시·군 이름이라 넣지 않는다.
    private static final Set<String> PROVINCES = Set.of(("서울 서울시 서울특별시 부산 부산시 부산광역시 대구 대구시 대구광역시 인천 인천시 인천광역시 광주 광주광역시 "
                    + "전남광주통합특별시 대전 대전시 대전광역시 울산 울산시 울산광역시 세종 세종시 세종특별자치시 "
                    + "경기 경기도 강원 강원도 강원특별자치도 충북 충청북도 충남 충청남도 "
                    + "전북 전라북도 전북특별자치도 전남 전라남도 경북 경상북도 경남 경상남도 "
                    + "제주 제주도 제주특별자치도")
            .split(" "));

    private final JobPostingRepository jobPostingRepository;
    private final RegionRepository regionRepository;
    private final Clock clock;

    GojobsCollector(JobPostingRepository jobPostingRepository, RegionRepository regionRepository, Clock clock) {
        this.jobPostingRepository = jobPostingRepository;
        this.regionRepository = regionRepository;
        this.clock = clock;
    }

    @Override
    public String key() {
        return "gojobs";
    }

    @Override
    public Set<String> hosts() {
        return Set.of(HOST);
    }

    @Override
    public String urlPrefix() {
        return DETAIL;
    }

    @Override
    public int maxPostings() {
        return MAX_PAGES * PAGE_SIZE;
    }

    /**
     * 빈 쪽이 나올 때까지 읽는다. 다 읽었는지 믿을 수 없으면 예외를 던져 이번 회차에는 아무것도 저장하거나 마감하지 않는다. 마지막 쪽
     * 링크는 끝을 정하는 데 쓰지 않고, 검색 조건이 먹지 않았거나 중간 쪽이 빈 것을 알아보는 데만 쓴다.
     */
    @Override
    public List<PostingTask> list(CrawlSession session) {
        LocalDate today = LocalDate.now(clock);
        String list = LIST + today + "&pageIndex=";
        Map<String, Row> rows = new LinkedHashMap<>();
        boolean repeated = false;
        int lastLink = 0;
        for (int page = 1; page <= MAX_PAGES; page++) {
            URI uri = URI.create(list + page);
            Document document = session.get(uri).html();
            Element table = document.selectFirst("table:has(caption:contains(모집공고 리스트))");
            if (table == null) {
                throw unreadable(uri);
            }
            if (page == 1) {
                lastLink = lastLink(document);
                if (lastLink > MAX_PAGES) {
                    throw unreadable(uri);
                }
            }
            List<Element> found = table.select("tr:has(td)");
            if (found.size() == 1 && isEmptyNotice(found.getFirst())) {
                // 마지막 쪽 링크는 실제 끝보다 한 쪽 클 때가 있다.
                if (page < lastLink) {
                    throw unreadable(uri);
                }
                return tasks(session, rows.values(), repeated);
            }
            // 행이 없거나 다른 안내, 깨진 행이 섞인 쪽은 끝으로 보지 않는다.
            if (found.isEmpty()) {
                throw unreadable(uri);
            }
            for (Element element : found) {
                Row row = Row.of(element);
                if (row == null || isPast(row.deadline(), today)) {
                    throw unreadable(uri);
                }
                repeated |= rows.put(row.number(), row) != null;
            }
        }
        throw unreadable(URI.create(list + MAX_PAGES));
    }

    private List<PostingTask> tasks(CrawlSession session, Collection<Row> rows, boolean repeated) {
        List<PostingTask> tasks = new ArrayList<>(rows.stream()
                .filter(row -> !NOTICE.matcher(row.title()).find())
                .filter(row -> !OTHER_KINDS.contains(row.kind()))
                .<PostingTask>map(row -> () -> posting(session, row))
                .toList());
        if (repeated) {
            // 읽는 사이에 목록이 밀렸다. 받은 것은 저장하되 실패 하나를 남겨 사라진 공고를 판단하지 않게 한다.
            tasks.add(() -> {
                throw new IllegalStateException("같은 공고가 두 번 옴");
            });
        }
        return tasks;
    }

    /** 실제 화면에서 확인한 빈 쪽 안내 행. 구조와 문구가 모두 같아야 한다. */
    private static boolean isEmptyNotice(Element row) {
        List<Element> cells = row.select("> td");
        if (cells.size() != 1) {
            return false;
        }
        Element cell = cells.getFirst();
        return cell.hasClass("emptyRow")
                && cell.attr("colspan").equals("6")
                && cell.text().equals("자료가 없습니다.");
    }

    private static int lastLink(Document document) {
        return document.select("[onclick*=fn_egov_link_page]").stream()
                .map(link -> PAGE_LINK.matcher(link.attr("onclick")))
                .filter(Matcher::find)
                .mapToInt(match -> Integer.parseInt(match.group(1)))
                .max()
                .orElse(0);
    }

    /** 접수 중인 공고만 달라고 했으므로, 지난 마감일이 보이면 조건이 먹지 않은 것이다. */
    private static boolean isPast(String deadline, LocalDate today) {
        return DATE.matcher(deadline).matches() && LocalDate.parse(deadline).isBefore(today);
    }

    private static CrawlException unreadable(URI uri) {
        return new CrawlException(Reason.REQUEST, uri);
    }

    private CollectedPosting posting(CrawlSession session, Row row) {
        String url = DETAIL + row.number();
        return new CollectedPosting(
                row.company(),
                row.title(),
                // 새 공고만 상세를 연다. 이미 있는 공고에 지역을 비워 보내면 저장된 지역이 지워진다.
                jobPostingRepository
                        .findByOwnerUserIdIsNullAndSourceUrl(url)
                        .map(this::savedRegion)
                        .orElseGet(() -> Optional.ofNullable(region(session, URI.create(url))))
                        .orElse(null),
                null,
                row.deadline().equals(OPEN_ENDED) ? null : LocalDate.parse(row.deadline()),
                url);
    }

    private Optional<String> savedRegion(JobPosting posting) {
        return Optional.ofNullable(posting.getRegion())
                .flatMap(region -> regionRepository.findById(region.getId()))
                .map(Region::getName);
    }

    /** 새 공고의 지역. 근무지 칸의 주소가 모두 분명하고 한 지역으로 모일 때만 넣고, 아니거나 칸이 없으면 null. */
    private String region(CrawlSession session, URI uri) {
        Document detail = session.get(uri).html();
        Element label = detail.selectFirst("th:contains(근무지역)");
        // 근무지역을 적지 않은 공고는 칸이 통째로 없다. 공고명과 기관명 칸이 있으면 상세 화면은 맞다.
        if (label == null
                && detail.selectFirst("th:contains(공고명)") != null
                && detail.selectFirst("th:contains(기관명)") != null) {
            return null;
        }
        if (label == null || label.nextElementSibling() == null) {
            throw new IllegalStateException("상세 화면 모양이 다름");
        }
        Element cell = label.nextElementSibling();
        // 줄이 나뉜 칸은 여러 곳을 나누는 방식을 확인하지 못해서 비운다.
        if (!cell.select("br").isEmpty() || cell.select("p, div, li").size() > 1) {
            return null;
        }
        String addresses = cell.wholeText().replace('\u00a0', ' ');
        List<String> regions = Arrays.stream(addresses.split(",", -1))
                .map(address -> regionOf(address.strip()))
                .distinct()
                .toList();
        return regions.size() == 1 ? regions.getFirst() : null;
    }

    /** 주소 하나의 지역. 모르는 기호나 줄바꿈, 다른 시·도 이름이 있으면 null. */
    private static String regionOf(String address) {
        if (!ADDRESS.matcher(address).matches()) {
            return null;
        }
        // 시·도는 첫 낱말로만 본다. 통째로 보면 "해운대구"가 대구에, "경기도 광주시"가 광주에 걸린다.
        List<String> words = List.of(address.split(" +"));
        boolean another = words.stream().skip(1).anyMatch(word -> PROVINCES.contains(word) || MORE.contains(word));
        if (!PROVINCES.contains(words.getFirst()) || another) {
            return null;
        }
        return KoreanLocations.region(List.of(words.getFirst()));
    }

    /** 목록 한 행에서 쓰는 값만. 문서를 붙잡지 않게 글로 옮겨 담는다. */
    private record Row(String kind, String number, String title, String company, String deadline) {

        /** 공고 링크나 칸을 읽지 못하면 null. */
        static Row of(Element row) {
            List<Element> cells = row.select("> td");
            Matcher view = VIEW.matcher(row.select("a[href*=fn_apmView]").attr("href"));
            if (!view.find() || cells.size() < 5) {
                return null;
            }
            return new Row(
                    view.group(1),
                    view.group(2),
                    cells.get(1).text(),
                    cells.get(2).text(),
                    cells.get(4).text());
        }
    }
}
