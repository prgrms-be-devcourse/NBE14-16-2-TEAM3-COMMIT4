package com.back.domain.posting.crawl;

import com.back.domain.posting.entity.Company;
import com.back.domain.posting.entity.JobPosting;
import com.back.domain.posting.entity.PostingContent;
import com.back.domain.posting.entity.PostingRequirement;
import com.back.domain.posting.repository.CompanyRepository;
import com.back.domain.posting.repository.JobPostingRepository;
import com.back.domain.posting.repository.PostingRequirementRepository;
import com.back.domain.reference.entity.Education;
import com.back.domain.reference.entity.JobCategory;
import com.back.domain.reference.entity.Region;
import com.back.domain.reference.repository.RegionRepository;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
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
    private final PostingRequirementRepository requirementRepository;
    private final CrawlProperties properties;
    private final Clock clock;
    private final EntityManager entityManager;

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
            // 요건 정리와 같은 순서로 공고를 먼저 잠근다. 잠근 뒤의 값으로 비교하고, AI 가 요건을 저장하는 중이면 끝나기를 기다린다.
            entityManager.refresh(posting, LockModeType.PESSIMISTIC_WRITE);
            Result result = Result.DUPLICATE;
            Long changedPostingId = null;
            if (!content.contentHash().equals(posting.getContentHash())) {
                // 고치기 전의 값과 비교한다.
                changedPostingId = isVisiblyChanged(posting, content) ? posting.getId() : null;
                posting.recollect(content);
                result = Result.UPDATED;
            } else if (posting.recategorize(content.jobCategory())) {
                result = Result.UPDATED;
            }
            syncEducation(posting, collected.minEducation());
            // 늘어난 마감일로 판단하도록 고친 뒤에 본다.
            return new Saved(result, posting.seenAgain(LocalDate.now(clock)), changedPostingId);
        }
        Company company = companyRepository
                .findFirstByNameOrderById(companyName)
                .orElseGet(() -> companyRepository.save(new Company(companyName, null, null)));
        JobPosting created = jobPostingRepository.save(JobPosting.crawled(company, url.get(), content));
        syncEducation(created, collected.minEducation());
        return new Saved(Result.CREATED, false, null);
    }

    /**
     * 회원에게 보이는 제목, 지역, 경력, 마감일이 바뀌었는지. 비어 있던 지역이 채워진 것은 뺀다. 지역 원문을 저장하지 않아 지역 표가 늘어난 것과 가려낼
     * 수 없다.
     */
    private static boolean isVisiblyChanged(JobPosting posting, PostingContent content) {
        Region before = posting.getRegion();
        Long afterId = content.region() == null ? null : content.region().getId();
        return !Objects.equals(posting.getTitle(), content.title())
                || !Objects.equals(posting.getExperience(), content.experience())
                || !Objects.equals(posting.getDeadline(), content.deadline())
                || (before != null && !before.getId().equals(afterId));
    }

    /** 수집처가 알려 준 학력은 AI 없이 필수 요건 한 줄로 둔다. 달라졌으면 그 줄을 바꾼다. */
    private void syncEducation(JobPosting posting, Education education) {
        List<PostingRequirement> rows = requirementRepository.findByPostingIdOrderBySortOrderAscIdAsc(posting.getId());
        List<PostingRequirement> current = rows.stream()
                .filter(row -> row.getSortOrder() == PostingRequirement.COLLECTED_EDUCATION_ORDER)
                .toList();
        Education before = current.isEmpty() ? null : current.getFirst().getMinEducation();
        if (before == education) {
            return;
        }
        requirementRepository.deleteAll(current);
        if (education != null) {
            requirementRepository.save(PostingRequirement.collectedEducation(posting, education));
            // AI 가 정리한 줄의 학력 기준은 비워 두 번 세지 않는다. 고치는 쿼리는 방금 저장된 줄까지 본다.
            requirementRepository.clearOrganizedEducation(posting.getId());
        }
        jobPostingRepository.deleteRecommendations(posting.getId());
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
    static Optional<String> normalize(String url) {
        if (url == null) {
            return Optional.empty();
        }
        try {
            URI uri = new URI(url.strip());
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
