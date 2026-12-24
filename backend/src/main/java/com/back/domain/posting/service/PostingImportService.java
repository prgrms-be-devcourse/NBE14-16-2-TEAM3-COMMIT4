package com.back.domain.posting.service;

import com.back.domain.application.repository.ApplicationRepository;
import com.back.domain.application.service.ApplicationCreator;
import com.back.domain.posting.crawl.PageContent;
import com.back.domain.posting.crawl.PostingPageReader;
import com.back.domain.posting.crawl.ReadPosting;
import com.back.domain.posting.dto.PostingImportPreviewResponse;
import com.back.domain.posting.dto.PostingImportRequest;
import com.back.domain.posting.dto.PostingImportResponse;
import com.back.domain.posting.entity.Company;
import com.back.domain.posting.entity.JobPosting;
import com.back.domain.posting.entity.PostingContent;
import com.back.domain.posting.repository.CompanyRepository;
import com.back.domain.posting.repository.JobPostingRepository;
import com.back.domain.posting.requirement.RequirementCopier;
import com.back.global.exception.BusinessException;
import com.back.global.exception.ErrorCode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.LongStream;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionOperations;

/**
 * 주소로 공고 가져오기. 찾는 순서는 이미 담은 공고, 수집 공고, 내 공고(담았다가 뺀 것 포함)이고 둘 다 없을 때만 새로 만든다.
 *
 * <p>사이트를 읽는 동안 DB 연결을 붙잡지 않으려고 트랜잭션 밖에서 읽는다.
 */
@Service
@RequiredArgsConstructor
public class PostingImportService {

    private final PostingImportGuard guard;
    private final PostingPageReader reader;
    private final JobPostingRepository postingRepository;
    private final CompanyRepository companyRepository;
    private final ApplicationRepository applicationRepository;
    private final ApplicationCreator applicationCreator;
    private final RequirementCopier requirementCopier;
    private final TransactionOperations transaction;
    private final PostingImportMetrics metrics;

    public PostingImportPreviewResponse preview(long userId, String url) {
        return measured("preview", () -> previewOf(userId, url), this::resultOf);
    }

    public PostingImportResponse add(long userId, PostingImportRequest request) {
        return measured("add", () -> addOf(userId, request), this::resultOf);
    }

    private PostingImportPreviewResponse previewOf(long userId, String url) {
        ImportAddress address = ImportAddress.parse(url);
        return guard.run(userId, () -> {
            Optional<PostingImportPreviewResponse> saved = transaction.execute(
                    status -> find(userId, address.candidates()).map(posting -> existing(address, posting)));
            if (saved.isPresent()) {
                return saved.get();
            }
            ReadPosting read = read(address);
            PageContent content = read.content();
            return transaction.execute(status -> find(userId, address.candidatesWith(read.finalUri()))
                    .map(posting -> existing(address, posting))
                    .orElseGet(() -> new PostingImportPreviewResponse(
                            address.stored(), content.companyName(), content.title(), content.deadline(), null)));
        });
    }

    private PostingImportResponse addOf(long userId, PostingImportRequest request) {
        ImportAddress address = ImportAddress.parse(request.url());
        return guard.run(userId, () -> {
            Optional<JobPosting> saved = find(userId, address.candidates());
            if (saved.isPresent()) {
                return apply(userId, saved.get());
            }
            ReadPosting read = read(address);
            List<String> candidates = address.candidatesWith(read.finalUri());
            PostingImportResponse response;
            try {
                response = transaction.execute(status -> create(userId, request, address, read.content(), candidates));
            } catch (DataIntegrityViolationException e) {
                // 잠금이 만료돼 겹쳤거나, 경로의 대소문자만 다른 내 공고가 있다. 다른 공고를 담지는 않는다.
                return apply(
                        userId, find(userId, candidates).orElseThrow(() -> new BusinessException(ErrorCode.CONFLICT)));
            }
            if (response.created() && !response.reused()) {
                guard.countNew(userId);
            }
            return response;
        });
    }

    private <T> T measured(String step, Supplier<T> work, Function<T, String> result) {
        try {
            T response = work.get();
            metrics.count(step, result.apply(response), "none");
            return response;
        } catch (BusinessException e) {
            metrics.count(step, "failed", e.getErrorCode().getCode());
            throw e;
        }
    }

    private String resultOf(PostingImportPreviewResponse response) {
        return response.existingPostingId() == null ? "read" : "existing";
    }

    private String resultOf(PostingImportResponse response) {
        if (response.reused()) {
            return "reused";
        }
        return response.created() ? "created" : "existing";
    }

    private ReadPosting read(ImportAddress address) {
        long started = System.nanoTime();
        String result = "failed";
        try {
            ReadPosting read = reader.read(address.fetch());
            result = "success";
            return read;
        } finally {
            metrics.fetched(result, started);
        }
    }

    private PostingImportResponse create(
            long userId,
            PostingImportRequest request,
            ImportAddress address,
            PageContent content,
            List<String> candidates) {
        // 트랜잭션의 첫 조회여야 한다. 먼저 읽으면 잠그기 전의 옛 목록을 본다.
        if (applicationRepository.lockUser(userId).isEmpty()) {
            throw new BusinessException(ErrorCode.LOGIN_REQUIRED);
        }
        Optional<JobPosting> saved = find(userId, candidates);
        if (saved.isPresent()) {
            return apply(userId, saved.get());
        }
        String hash = hash(content.description());
        Optional<JobPosting> source =
                hash == null ? Optional.empty() : requirementCopier.findSource(address.stored(), hash);
        if (source.isEmpty()) {
            guard.requireDailyRoom(userId);
        }
        String companyName = request.companyName().strip();
        Company company = companyRepository
                .findByExactName(companyName)
                .orElseGet(() -> companyRepository.save(new Company(companyName, null, null)));
        JobPosting posting = postingRepository.save(JobPosting.importedBy(
                userId,
                company,
                address.stored(),
                new PostingContent(
                        request.title().strip(),
                        null,
                        null,
                        null,
                        null,
                        request.deadline(),
                        null,
                        content.description(),
                        hash)));
        if (source.isPresent()) {
            requirementCopier.copy(source.get(), posting);
        } else if (content.description() == null) {
            // 정리할 글이 없어 "정리 중"으로 남지 않게 한다.
            posting.requirementsFailed();
        }
        Long applicationId =
                applicationCreator.create(userId, posting).application().getId();
        return new PostingImportResponse(posting.getId(), applicationId, true, source.isPresent());
    }

    private PostingImportResponse apply(long userId, JobPosting posting) {
        Long applicationId =
                applicationCreator.create(userId, posting).application().getId();
        return new PostingImportResponse(posting.getId(), applicationId, false, false);
    }

    private PostingImportPreviewResponse existing(ImportAddress address, JobPosting posting) {
        return new PostingImportPreviewResponse(
                address.stored(),
                posting.getCompany().getName(),
                posting.getTitle(),
                posting.getDeadline(),
                posting.getId());
    }

    // 이미 내 지원이 있는 공고가 먼저다. 내가 담은 뒤에 같은 주소를 수집해도 지원이 늘지 않는다.
    private Optional<JobPosting> find(long userId, List<String> candidates) {
        // 주인 없는 공고는 0 으로 찾는다. DB 는 대소문자를 구분하지 않아 글자 그대로 같은 것을 다시 고른다.
        List<JobPosting> found = LongStream.of(0, userId)
                .boxed()
                .flatMap(owner -> postingRepository.findByOwnerKeyAndSourceUrls(owner, candidates).stream()
                        .filter(posting -> candidates.contains(posting.getSourceUrl()))
                        .sorted(Comparator.comparingInt(posting -> candidates.indexOf(posting.getSourceUrl()))))
                .toList();
        return found.stream()
                .filter(posting -> applicationRepository
                        .findByUserIdAndPostingId(userId, posting.getId())
                        .isPresent())
                .findFirst()
                .or(() -> found.stream().findFirst());
    }

    /** 본문만 넣는다. 제목, 회사, 마감일은 사용자가 고칠 수 있다. 본문이 없으면 null. */
    private static String hash(String description) {
        if (description == null) {
            return null;
        }
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(description.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
