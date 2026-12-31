package com.back.domain.posting.crawl;

import java.net.URI;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * 마이다스 채용 시스템(회사.recruiter.co.kr). 화면이 스크립트로 그려져, 화면이 부르는 목록 API 를 읽는다. 모든 회사가 같은 주소를 쓰고
 * prefix 머리글로 갈린다.
 *
 * <p>접수중인 공고만 담는다. 목록에 근무지가 없어 지역은 비운다. 원문은 요건을 정리할 때 상세 API 로
 * 공고 한 건씩 읽는다. 첨부 파일과 /resources 는 요청하지 않는다.
 */
class MidasCollector extends AtsCollector {

    private static final String HOST = "api-recruiter.recruiter.co.kr";
    private static final URI LIST = URI.create("https://" + HOST + "/position/v1/jobflex");
    private static final String DETAIL = "https://" + HOST + "/position/v2/jobflex/";
    // 연락처를 지운 글의 글자가 이보다 적으면 그림뿐인 공고로 본다.
    private static final int MIN_LETTERS = 50;
    private static final String IN_SUBMISSION = "IN_SUBMISSION";
    // 접수 전, 접수중, 접수 마감
    private static final Set<String> STATUSES = Set.of("PRE_SUBMISSION", IN_SUBMISSION, "POST_SUBMISSION");
    private static final int PAGE_SIZE = 100;
    // 끝없이 읽지 않게 두는 상한
    private static final int MAX_PAGES = 10;
    // 뽑는 자리가 없이 지원서를 받아 두기만 하는 글. 바로 뒤에 직무를 뜻하는 말이 이어지면 채용 공고다
    private static final Pattern TALENT_POOL = Pattern.compile(
            "(?:인재\\s*(?:풀|pool)|인력\\s*풀|인재\\s*DB|talent\\s*pool)(?!\\s*(?:운영|관리|담당|매니저))", Pattern.CASE_INSENSITIVE);
    private static final Map<String, String> EXPERIENCE = Map.of(
            "NEW", "신입",
            "CAREER", "경력",
            "NEW_CAREER", "신입/경력",
            "INTERNSHIP", "인턴",
            "ANY", "경력 무관",
            "FIELD_DIFFERENCE", "분야별 상이");

    private final Map<String, String> headers;
    private final ObjectMapper objectMapper;

    MidasCollector(String name, String companyName, ObjectMapper objectMapper) {
        super("midas-" + name, companyName, "https://" + name + ".recruiter.co.kr/career/jobs/", HOST, objectMapper);
        this.headers = Map.of("prefix", name + ".recruiter.co.kr");
        this.objectMapper = objectMapper;
    }

    @Override
    public List<PostingTask> list(CrawlSession session) {
        List<Job> jobs = new ArrayList<>();
        Set<Integer> numbers = new HashSet<>();
        int total = -1;
        int received = 0;
        boolean complete = true;
        for (int page = 1; page <= MAX_PAGES; page++) {
            JsonNode body = read(session, page);
            JsonNode count = body.path("pagination").path("totalCount");
            JsonNode items = body.path("list");
            if (!count.isInt() || !items.isArray()) {
                throw unreadable(LIST);
            }
            // 읽는 사이에 공고가 늘거나 줄면 쪽이 밀려 빠지는 것이 있다.
            complete &= total < 0 || total == count.asInt();
            total = count.asInt();
            for (JsonNode item : items) {
                JsonNode number = item.path("positionSn");
                String status = text(item.path("submissionStatus"));
                if (!number.isInt() || status.isEmpty()) {
                    throw unreadable(LIST);
                }
                received++;
                complete &= numbers.add(number.asInt());
                // 모르는 상태면 접수중인지 알 수 없다. 끝난 것으로 보고 마감하지 않는다.
                complete &= STATUSES.contains(status);
                String title = text(item.path("title"));
                if (status.equals(IN_SUBMISSION) && !TALENT_POOL.matcher(title).find()) {
                    jobs.add(job(item, title, urlPrefix() + number.asInt()));
                }
            }
            if (received >= total || items.isEmpty()) {
                break;
            }
        }
        return tasks(session, jobs, complete && received == total);
    }

    /** 공고 글 칸(jobDescription)만 읽는다. */
    @Override
    public Optional<String> readBody(CrawlSession session, String url) {
        String number = postingNumber(url);
        if (!number.matches("\\d+")) {
            return Optional.empty();
        }
        URI uri = URI.create(DETAIL + number);
        JsonNode item = read(uri, session.get(uri, headers).text());
        JsonNode description = item.path("jobDescription");
        if (!description.isString() && !description.isNull()) {
            throw unreadable(uri);
        }
        if (!IN_SUBMISSION.equals(text(item.path("submissionStatus")))) {
            return Optional.empty();
        }
        String body = plain(text(description));
        long letters = ContactRemover.remove(body)
                .codePoints()
                .filter(Character::isLetterOrDigit)
                .count();
        return Optional.of(letters < MIN_LETTERS ? "" : body);
    }

    private JsonNode read(CrawlSession session, int page) {
        String request = objectMapper.writeValueAsString(Map.of(
                "pageableRq", Map.of("page", page, "size", PAGE_SIZE, "sort", List.of()),
                "filter", Map.of("submissionStatusList", List.of(IN_SUBMISSION))));
        return read(LIST, session.post(LIST, headers, request).text());
    }

    private static Job job(JsonNode item, String title, String url) {
        // 시간대 없이 한국 시각을 준다. 상시채용은 마감 시각이 없다.
        String end = text(item.path("endDateTime"));
        return new Job(
                title,
                url,
                true,
                false,
                List.of(),
                false,
                end.isEmpty() ? "" : end + "+09:00",
                EXPERIENCE.get(text(item.path("careerType"))));
    }
}
