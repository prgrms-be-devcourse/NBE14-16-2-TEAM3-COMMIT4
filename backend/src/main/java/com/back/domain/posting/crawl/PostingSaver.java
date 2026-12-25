package com.back.domain.posting.crawl;

import com.back.domain.posting.entity.Company;
import com.back.domain.posting.entity.JobPosting;
import com.back.domain.posting.entity.PostingContent;
import com.back.domain.posting.repository.CompanyRepository;
import com.back.domain.posting.repository.JobPostingRepository;
import com.back.domain.recommendation.event.RecommendationStale;
import com.back.domain.reference.entity.JobCategory;
import com.back.domain.reference.entity.Region;
import com.back.domain.reference.repository.RegionRepository;
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 수집한 값을 저장한다. 같은 주소는 새로 만들지 않고, 사실 값이 바뀌었을 때만 고친다. */
@Service
@RequiredArgsConstructor
public class PostingSaver {

    public enum Result {
        CREATED,
        UPDATED,
        DUPLICATE,
        SKIPPED
    }

    /**
     * 저장 결과.
     *
     * @param reopened 닫혀 있던 공고를 다시 열었는지
     * @param changedPostingId 담은 회원에게 알릴 만큼 내용이 바뀐 공고. 아니면 null
     */
    public record Saved(Result result, boolean reopened, Long changedPostingId) {}

    private static final int MAX_COMPANY = 100;
    private static final int MAX_TITLE = 200;
    private static final int MAX_EXPERIENCE = 50;
    private static final int MAX_URL = 700;

    private final JobPostingRepository jobPostingRepository;
    private final CompanyRepository companyRepository;
    private final RegionRepository regionRepository;
    private final CrawlProperties properties;
    private final Clock clock;
    private final ApplicationEventPublisher events;

    @Transactional
    public Saved save(CollectedPosting collected) {
        String companyName = strip(collected.companyName());
        String title = strip(collected.title());
        Optional<String> url = normalize(collected.sourceUrl());
        if (companyName == null
                || companyName.length() > MAX_COMPANY
                || title == null
                || url.isEmpty()
                || properties.isBlocked(companyName)) {
            return new Saved(Result.SKIPPED, false, null);
        }
        PostingContent content = content(collected, cut(title, MAX_TITLE));
        Optional<JobPosting> existing = jobPostingRepository.findByOwnerUserIdIsNullAndSourceUrl(url.get());
        if (existing.isPresent()) {
            JobPosting posting = existing.get();
            Result result = Result.DUPLICATE;
            Long changedPostingId = null;
            if (!content.contentHash().equals(posting.getContentHash())) {
                // 고치기 전의 값과 비교한다.
                changedPostingId = isVisiblyChanged(posting, content) ? posting.getId() : null;
                posting.recollect(content);
                // 요건을 다시 정리할 때까지 추천에서 뺀다
                jobPostingRepository.clearRecommendations(posting.getId());
                result = Result.UPDATED;
            } else if (posting.recategorize(content.jobCategory())) {
                result = Result.UPDATED;
                events.publishEvent(new RecommendationStale.Posting(posting.getId()));
            }
            // 늘어난 마감일로 판단하도록 고친 뒤에 본다.
            boolean reopened = posting.seenAgain(LocalDate.now(clock));
            if (reopened) {
                events.publishEvent(new RecommendationStale.Posting(posting.getId()));
            }
            return new Saved(result, reopened, changedPostingId);
        }
        Company company = companyRepository
                .findByExactName(companyName)
                .orElseGet(() -> companyRepository.save(new Company(companyName, null, null)));
        jobPostingRepository.save(JobPosting.crawled(company, url.get(), content));
        return new Saved(Result.CREATED, false, null);
    }

    /**
     * 회원에게 보이는 제목, 지역, 경력, 마감일이 바뀌었는지. 비어 있던 지역과 경력이 채워진 것은 뺀다. 지역 표가 늘거나 수집기가 값을 새로 읽게 된 것과
     * 가려낼 수 없다.
     */
    private static boolean isVisiblyChanged(JobPosting posting, PostingContent content) {
        Region before = posting.getRegion();
        Long afterId = content.region() == null ? null : content.region().getId();
        return !Objects.equals(posting.getTitle(), content.title())
                || (posting.getExperience() != null && !Objects.equals(posting.getExperience(), content.experience()))
                || !Objects.equals(posting.getDeadline(), content.deadline())
                || (before != null && !before.getId().equals(afterId));
    }

    private PostingContent content(CollectedPosting collected, String title) {
        String fullExperience = strip(collected.experience());
        CareerYears career = CareerYears.parse(fullExperience);
        String experience = cut(fullExperience, MAX_EXPERIENCE);
        String regionName = strip(collected.regionName());
        Region region = regionName == null
                ? null
                : regionRepository.findByName(regionName).orElse(null);
        Long regionId = region == null ? null : region.getId();
        JobCategory category = collected.jobCategory();
        // 해시가 바뀌면 요건을 다시 정리하므로 직무는 넣지 않는다.
        String hash = hash(title, experience, collected.deadline(), regionId);
        // 본문은 저장하지 않는다.
        return new PostingContent(
                title, category, experience, career.min(), career.max(), collected.deadline(), region, null, hash);
    }

    /**
     * 추적용 값을 뺀 주소. https 주소가 아니거나 너무 길면 비어 있다. 상세 페이지가 없는 수집처가 공고를 구분하려고 붙인 '#' 뒤는
     * 남긴다.
     */
    public static Optional<String> normalize(String url) {
        if (url == null) {
            return Optional.empty();
        }
        // 한글을 먼저 바꿔, 수집한 것과 사용자가 넣은 것이 한 모양이 되고 길이도 바꾼 뒤에 잰다.
        Optional<String> ascii = AsciiAddress.of(url);
        if (ascii.isEmpty()) {
            return Optional.empty();
        }
        try {
            URI uri = new URI(ascii.get());
            if (!"https".equalsIgnoreCase(uri.getScheme()) || uri.getHost() == null) {
                return Optional.empty();
            }
            StringBuilder result = new StringBuilder("https://")
                    .append(uri.getRawAuthority().toLowerCase(Locale.ROOT))
                    .append(uri.getRawPath());
            String query = uri.getRawQuery() == null
                    ? ""
                    : Arrays.stream(uri.getRawQuery().split("&"))
                            .filter(part -> !isTracking(part))
                            .collect(Collectors.joining("&"));
            if (!query.isEmpty()) {
                result.append('?').append(query);
            }
            if (uri.getRawFragment() != null) {
                result.append('#').append(uri.getRawFragment());
            }
            return result.length() > MAX_URL ? Optional.empty() : Optional.of(result.toString());
        } catch (URISyntaxException e) {
            return Optional.empty();
        }
    }

    private static boolean isTracking(String queryPart) {
        String name = queryPart.toLowerCase(Locale.ROOT);
        return name.startsWith("utm_") || name.startsWith("fbclid=") || name.startsWith("gclid=");
    }

    private static String hash(Object... values) {
        String joined = Stream.of(values).map(Objects::toString).collect(Collectors.joining("\n"));
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(joined.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String strip(String value) {
        return value == null || value.isBlank() ? null : value.strip();
    }

    private static String cut(String value, int max) {
        if (value == null || value.length() <= max) {
            return value;
        }
        int end = Character.isHighSurrogate(value.charAt(max - 1)) ? max - 1 : max;
        return value.substring(0, end);
    }
}
