package com.back.domain.recommendation.service;

import com.back.domain.career.entity.CareerProfile;
import com.back.domain.career.repository.CareerProfileRepository;
import com.back.domain.document.entity.DocType;
import com.back.domain.document.entity.NormalizedDocument;
import com.back.domain.document.repository.BaseDocumentRepository;
import com.back.domain.document.repository.NormalizedDocumentRepository;
import com.back.domain.posting.entity.JobPosting;
import com.back.domain.posting.entity.PostingRequirement;
import com.back.domain.posting.entity.RequirementStatus;
import com.back.domain.posting.repository.JobPostingRepository;
import com.back.domain.posting.repository.PostingRequirementRepository;
import com.back.domain.posting.repository.PostingRequirementSkillRepository;
import com.back.domain.recommendation.repository.RecommendationScoreRepository;
import com.back.domain.recommendation.repository.RecommendationWriter;
import com.back.domain.recommendation.repository.RecommendationWriter.MatchRow;
import com.back.domain.recommendation.repository.RecommendationWriter.ScoreRow;
import com.back.domain.recommendation.service.ScoreCalculator.Match;
import com.back.domain.recommendation.service.ScoreCalculator.RequiredSkill;
import com.back.domain.recommendation.service.ScoreCalculator.Requirement;
import com.back.domain.recommendation.service.ScoreCalculator.Score;
import com.back.domain.reference.entity.Region;
import com.back.global.exception.BusinessException;
import com.back.global.exception.ErrorCode;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.ConcurrencyFailureException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/** 추천 점수를 계산해 저장한다. 회원 한 명의 공고 묶음이 트랜잭션 하나다. */
@Slf4j
@Service
public class RecommendationService {

    // 회원 행을 잠그는 동안 프로필 저장과 업로드가 기다리므로 나눠서 쓴다
    private static final int CHUNK = 200;

    private final ScoreCalculator calculator;
    private final RecommendationWriter writer;
    private final RecommendationMetrics metrics;
    private final RecommendationScoreRepository scoreRepository;
    private final CareerProfileRepository careerProfileRepository;
    private final BaseDocumentRepository baseDocumentRepository;
    private final NormalizedDocumentRepository normalizedDocumentRepository;
    private final JobPostingRepository jobPostingRepository;
    private final PostingRequirementRepository requirementRepository;
    private final PostingRequirementSkillRepository requirementSkillRepository;
    private final Clock clock;
    private final TransactionTemplate transaction;

    public RecommendationService(
            ScoreCalculator calculator,
            RecommendationWriter writer,
            RecommendationMetrics metrics,
            RecommendationScoreRepository scoreRepository,
            CareerProfileRepository careerProfileRepository,
            BaseDocumentRepository baseDocumentRepository,
            NormalizedDocumentRepository normalizedDocumentRepository,
            JobPostingRepository jobPostingRepository,
            PostingRequirementRepository requirementRepository,
            PostingRequirementSkillRepository requirementSkillRepository,
            Clock clock,
            PlatformTransactionManager transactionManager) {
        this.calculator = calculator;
        this.writer = writer;
        this.metrics = metrics;
        this.scoreRepository = scoreRepository;
        this.careerProfileRepository = careerProfileRepository;
        this.baseDocumentRepository = baseDocumentRepository;
        this.normalizedDocumentRepository = normalizedDocumentRepository;
        this.jobPostingRepository = jobPostingRepository;
        this.requirementRepository = requirementRepository;
        this.requirementSkillRepository = requirementSkillRepository;
        this.clock = clock;
        // 첫 조회가 회원 잠금이어야 해서 늘 새 트랜잭션을 연다. READ_COMMITTED 라 잠근 뒤의 최신 값을 읽고 빈틈 잠금도 없다
        this.transaction = new TransactionTemplate(transactionManager);
        this.transaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.transaction.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
    }

    /** 회원 한 명과 공고 하나. 회원이 볼 수 없는 공고면 NOT_FOUND. */
    public RecommendationStatus calculate(long userId, long postingId) {
        RecommendationStatus status = run(userId, List.of(postingId)).get(postingId);
        if (status == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND);
        }
        return status;
    }

    /**
     * 회원 한 명의 전체 공고. 새로 낼 수 있는 공고와, 마감 공고처럼 이미 줄이 있는 공고를 함께 고친다. 실패한 묶음이 있어도 남은 묶음을 계산한 뒤 첫 실패를
     * 던진다.
     */
    public void calculateForUser(long userId) {
        long started = System.nanoTime();
        Set<Long> ids = new LinkedHashSet<>(jobPostingRepository.findRecommendableIds(userId));
        ids.addAll(scoreRepository.findPostingIds(userId));
        RuntimeException failure = runInChunks(userId, ids.stream().sorted().toList(), new ArrayList<>());
        metrics.duration("user", started);
        metrics.user(failure == null);
        if (failure != null) {
            throw failure;
        }
    }

    /** 회원 한 명의 주어진 공고. 실패한 묶음이 있어도 남은 묶음을 계산하고, 계산하지 못한 공고를 돌려준다. */
    public List<Long> calculateForPostings(long userId, List<Long> postingIds) {
        List<Long> failed = new ArrayList<>();
        RuntimeException failure = runInChunks(userId, postingIds, failed);
        if (failure != null) {
            log.warn(
                    "추천 점수를 계산하지 못함 userId={} error={}",
                    userId,
                    failure.getClass().getName());
        }
        return failed;
    }

    /** 첫 실패를 돌려준다. 없으면 null. 실패한 묶음의 공고는 failed 에 담는다. */
    private RuntimeException runInChunks(long userId, List<Long> postingIds, List<Long> failed) {
        RuntimeException failure = null;
        for (int from = 0; from < postingIds.size(); from += CHUNK) {
            List<Long> chunk = postingIds.subList(from, Math.min(from + CHUNK, postingIds.size()));
            try {
                run(userId, chunk);
            } catch (RuntimeException e) {
                failure = failure == null ? e : failure;
                failed.addAll(chunk);
            }
        }
        return failure;
    }

    /** 공고 하나의 대상 회원 전체. 여러 회원을 함께 잠그지 않게 회원마다 따로 쓴다. */
    public void calculateForPosting(long postingId) {
        long started = System.nanoTime();
        scoreRepository
                .findUserIdsToCalculate(postingId)
                .forEach(userId -> isolated(userId, () -> run(userId, List.of(postingId))));
        metrics.duration("posting", started);
    }

    /** 대상 회원 전체의 전체 공고. 설정값이 바뀌었거나 놓친 계산을 메운다. */
    public void calculateAll() {
        scoreRepository.findAllUserIdsToCalculate().forEach(userId -> isolated(userId, () -> calculateForUser(userId)));
    }

    // 한 회원의 실패로 남은 회원을 거르지 않는다. 메시지에는 값이 섞일 수 있어 종류만 남긴다
    private void isolated(long userId, Runnable calculation) {
        try {
            calculation.run();
        } catch (RuntimeException e) {
            log.warn("추천 점수를 계산하지 못함 userId={} error={}", userId, e.getClass().getName());
        }
    }

    private Map<Long, RecommendationStatus> run(long userId, List<Long> postingIds) {
        Map<Long, RecommendationStatus> statuses;
        try {
            statuses = writeWithRetry(userId, postingIds);
        } catch (RuntimeException e) {
            metrics.failed(postingIds.size());
            throw e;
        }
        // 커밋된 결과만 센다
        statuses.values().forEach(metrics::result);
        return statuses;
    }

    private Map<Long, RecommendationStatus> writeWithRetry(long userId, List<Long> postingIds) {
        try {
            return transaction.execute(tx -> write(userId, postingIds));
        } catch (ConcurrencyFailureException | DataIntegrityViolationException e) {
            // 요건을 다시 정리하는 일과 겹치면 교착이 나거나 읽은 요건이 사라진다. 다시 읽으면 된다
            return transaction.execute(tx -> write(userId, postingIds));
        }
    }

    private Map<Long, RecommendationStatus> write(long userId, List<Long> postingIds) {
        Map<Long, RecommendationStatus> statuses = new HashMap<>();
        if (!writer.lockUser(userId)) {
            return statuses;
        }
        List<JobPosting> postings = jobPostingRepository.findVisibleForShare(postingIds, userId);
        CareerProfile profile = careerProfileRepository.findById(userId).orElse(null);
        Map<DocType, NormalizedDocument> bases = bases(userId);
        RecommendationStatus blocked = blockedByUser(profile, bases);
        UserFacts facts = blocked == null ? UserFacts.of(profile, bases) : null;
        Map<Long, List<Requirement>> requirements = blocked == null ? requirements(postings) : Map.of();

        List<ScoreRow> scores = new ArrayList<>();
        List<MatchRow> matches = new ArrayList<>();
        List<Long> unscored = new ArrayList<>();
        for (JobPosting posting : postings) {
            long postingId = posting.getId();
            RecommendationStatus status = blocked == null ? blockedByPosting(posting) : blocked;
            if (status == null) {
                Score score = calculator
                        .calculate(facts, requirements.getOrDefault(postingId, List.of()))
                        .orElse(null);
                if (score == null) {
                    status = RecommendationStatus.NOT_ENOUGH_REQUIREMENTS;
                } else {
                    status = RecommendationStatus.SCORED;
                    scores.add(new ScoreRow(
                            postingId,
                            score.required(),
                            score.preferred(),
                            score.talent(),
                            score.total(),
                            score.recommended() && mismatches(profile, posting).isEmpty()));
                    score.matches()
                            .forEach(match -> matches.add(new MatchRow(
                                    postingId,
                                    match.requirementId(),
                                    match.matched(),
                                    match.foundIn() == null
                                            ? null
                                            : match.foundIn().name())));
                }
            }
            if (status != RecommendationStatus.SCORED) {
                unscored.add(postingId);
            }
            statuses.put(postingId, status);
        }

        LocalDateTime now = LocalDateTime.now(clock).truncatedTo(ChronoUnit.MICROS);
        writer.upsertScores(userId, scores, now);
        writer.clearScores(userId, unscored, now);
        writer.replaceMatches(userId, statuses.keySet(), matches);
        return statuses;
    }

    /**
     * 저장하지 않고 지금 값으로 낸 판정.
     *
     * @param score 점수가 없으면 null
     * @param recommended 추천 조건까지 본 값
     * @param mismatches 추천 조건 가운데 어긋난 것의 이름
     * @param matches 요건 id 별 판정. 점수가 없어도 요건이 정리돼 있으면 채운다. 비교할 기준이 없는 요건은 없다
     */
    record Judgement(
            RecommendationStatus status,
            Score score,
            boolean recommended,
            List<String> mismatches,
            Map<Long, Match> matches) {}

    /** 저장하는 계산과 같은 규칙으로 판정만 한다. 한 시점의 값을 읽도록 부르는 쪽의 트랜잭션 안에서 부른다. */
    Judgement judge(long userId, JobPosting posting) {
        CareerProfile profile = careerProfileRepository.findById(userId).orElse(null);
        Map<DocType, NormalizedDocument> bases = bases(userId);
        RecommendationStatus blocked = blockedByUser(profile, bases);
        if (blocked == null) {
            blocked = blockedByPosting(posting);
        }
        if (blocked != null) {
            return new Judgement(blocked, null, false, List.of(), Map.of());
        }
        UserFacts facts = UserFacts.of(profile, bases);
        List<Requirement> requirements = requirements(List.of(posting)).getOrDefault(posting.getId(), List.of());
        Score score = calculator.calculate(facts, requirements).orElse(null);
        List<String> mismatches = mismatches(profile, posting);
        return new Judgement(
                score == null ? RecommendationStatus.NOT_ENOUGH_REQUIREMENTS : RecommendationStatus.SCORED,
                score,
                score != null && score.recommended() && mismatches.isEmpty(),
                mismatches,
                requirements.stream()
                        .flatMap(requirement -> calculator.judge(facts, requirement).stream())
                        .collect(Collectors.toMap(Match::requirementId, match -> match)));
    }

    /** 회원 쪽 까닭으로 계산할 수 없으면 그 까닭, 아니면 null. */
    private static RecommendationStatus blockedByUser(CareerProfile profile, Map<DocType, NormalizedDocument> bases) {
        if (profile == null) {
            return RecommendationStatus.CAREER_PROFILE_REQUIRED;
        }
        return bases.containsKey(DocType.RESUME) ? null : RecommendationStatus.BASE_RESUME_REQUIRED;
    }

    /** 공고 쪽 까닭으로 계산할 수 없으면 그 까닭, 아니면 null. */
    private static RecommendationStatus blockedByPosting(JobPosting posting) {
        if (posting.getRequirementStatus() == RequirementStatus.DONE) {
            return null;
        }
        return posting.getRequirementStatus() == RequirementStatus.FAILED
                ? RecommendationStatus.REQUIREMENTS_FAILED
                : RecommendationStatus.REQUIREMENTS_NOT_READY;
    }

    /** 추천 조건 가운데 어긋난 것의 이름. 공고에 값이 적혀 있고 회원이 고른 것과 다를 때만 어긋난다. 하나라도 있으면 추천에서 빼고 점수는 그대로다. */
    private static List<String> mismatches(CareerProfile profile, JobPosting posting) {
        List<String> names = new ArrayList<>();
        if (!allows(profile.getJobCategories(), posting.getJobCategory())) {
            names.add("직무");
        }
        // 지역은 안 읽은 프록시일 수 있어 객체가 아니라 id 로 비교한다
        if (!allows(
                profile.getRegions().stream().map(Region::getId).collect(Collectors.toSet()),
                posting.getRegion() == null ? null : posting.getRegion().getId())) {
            names.add("지역");
        }
        if (!allows(profile.getCompanySizes(), posting.getCompany().getCompanySize())) {
            names.add("회사 크기");
        }
        return names;
    }

    private static <T> boolean allows(Set<T> chosen, T value) {
        return value == null || chosen.isEmpty() || chosen.contains(value);
    }

    /** 검토 결과가 있는 베이스 문서. */
    private Map<DocType, NormalizedDocument> bases(long userId) {
        Map<DocType, NormalizedDocument> bases = new EnumMap<>(DocType.class);
        for (DocType docType : List.of(DocType.RESUME, DocType.PORTFOLIO, DocType.COVER_LETTER)) {
            baseDocumentRepository
                    .findVersionId(userId, docType)
                    .flatMap(normalizedDocumentRepository::findByDocumentVersionId)
                    .ifPresent(review -> bases.put(docType, review));
        }
        return bases;
    }

    /** 공고 id 별 요건. */
    private Map<Long, List<Requirement>> requirements(List<JobPosting> postings) {
        List<PostingRequirement> found = requirementRepository.findByPostingIdInOrderByPostingIdAscSortOrderAscIdAsc(
                postings.stream().map(JobPosting::getId).toList());
        Map<Long, List<RequiredSkill>> skills = requirementSkillRepository.findAllOfRequirements(found).stream()
                .collect(Collectors.groupingBy(
                        link -> link.getRequirement().getId(),
                        Collectors.mapping(
                                link -> new RequiredSkill(
                                        link.getSkill().getId(),
                                        link.getSkill().getGradeGroup(),
                                        link.getSkill().getGradeRank(),
                                        link.getMinScore()),
                                Collectors.toList())));
        return found.stream()
                .collect(Collectors.groupingBy(
                        requirement -> requirement.getPosting().getId(),
                        Collectors.mapping(
                                requirement -> new Requirement(
                                        requirement.getId(),
                                        requirement.getKind(),
                                        requirement.getTalentTag() == null
                                                ? null
                                                : requirement.getTalentTag().getId(),
                                        requirement.getMatchMode(),
                                        requirement.getMinCareerYears(),
                                        requirement.getMinEducation(),
                                        skills.getOrDefault(requirement.getId(), List.of())),
                                Collectors.toList())));
    }
}
