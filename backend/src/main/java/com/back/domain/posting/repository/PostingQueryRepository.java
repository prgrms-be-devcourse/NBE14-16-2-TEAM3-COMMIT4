package com.back.domain.posting.repository;

import static com.back.domain.application.entity.QApplication.application;
import static com.back.domain.posting.entity.QCompany.company;
import static com.back.domain.posting.entity.QJobPosting.jobPosting;
import static com.back.domain.posting.entity.QJobPostingSkill.jobPostingSkill;
import static com.back.domain.recommendation.entity.QRecommendationScore.recommendationScore;
import static com.back.domain.reference.entity.QRegion.region;
import static com.back.domain.reference.entity.QSkill.skill;

import com.back.domain.application.entity.Application;
import com.back.domain.career.repository.CareerProfileRepository;
import com.back.domain.posting.dto.CareerRange;
import com.back.domain.posting.dto.PostingCursor;
import com.back.domain.posting.dto.PostingSearchRequest;
import com.back.domain.posting.dto.PostingView;
import com.back.domain.posting.entity.JobPosting;
import com.back.domain.posting.entity.JobPostingSkill;
import com.back.domain.posting.entity.PostingStatus;
import com.querydsl.core.BooleanBuilder;
import com.querydsl.core.types.Projections;
import com.querydsl.core.types.dsl.BooleanExpression;
import com.querydsl.core.types.dsl.DateExpression;
import com.querydsl.core.types.dsl.Expressions;
import com.querydsl.jpa.JPAExpressions;
import com.querydsl.jpa.impl.JPAQueryFactory;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Repository;

/** 공고 목록 조회. */
@Repository
@RequiredArgsConstructor
public class PostingQueryRepository {

    private final JPAQueryFactory queryFactory;
    private final CareerProfileRepository careerProfileRepository;

    public List<JobPosting> findPage(
            Long userId, PostingSearchRequest search, LocalDate today, PostingCursor cursor, int limit) {
        return queryFactory
                .selectFrom(jobPosting)
                .join(jobPosting.company, company)
                .fetchJoin()
                .leftJoin(jobPosting.region, region)
                .fetchJoin()
                .where(filters(userId, search, today), after(cursor))
                .orderBy(jobPosting.deadline.asc().nullsLast(), jobPosting.id.asc())
                .limit(limit)
                .fetch();
    }

    public long count(Long userId, PostingSearchRequest search, LocalDate today) {
        return queryFactory
                .select(jobPosting.count())
                .from(jobPosting)
                .join(jobPosting.company, company)
                .where(filters(userId, search, today))
                .fetchOne();
    }

    /** 내게 추천된 공고 가운데 지원할 수 있는 것을 점수 높은 순으로 준다. */
    public List<JobPosting> findRecommended(Long userId, LocalDate today, int limit) {
        return queryFactory
                .selectFrom(jobPosting)
                .join(jobPosting.company, company)
                .fetchJoin()
                .leftJoin(jobPosting.region, region)
                .fetchJoin()
                .join(recommendationScore)
                .on(recommendationScore.posting.eq(jobPosting), recommendationScore.userId.eq(userId))
                .where(
                        recommendationScore.recommended.isTrue(),
                        visibleTo(userId),
                        stillOpen(today),
                        notTakenDown(),
                        jobPosting.sourceRemovedAt.isNull())
                .orderBy(recommendationScore.totalScore.desc(), jobPosting.id.asc())
                .limit(limit)
                .fetch();
    }

    public List<PostingDeadline> findDeadlines(Long userId, LocalDate from, LocalDate to, Set<PostingView> views) {
        DateExpression<LocalDate> removedOn =
                Expressions.dateTemplate(LocalDate.class, "cast({0} as LocalDate)", jobPosting.sourceRemovedAt);
        BooleanExpression listed = notTakenDown().and(removedOn.isNull().or(removedOn.goe(jobPosting.deadline)));
        // 추천은 직무, 연차, 기술을 다 채운 회원에게만 보인다. 아니면 점수 줄을 잇지 않는다(user_id 는 null 이 없다)
        BooleanExpression ownScore = careerProfileRepository.isFilled(userId)
                ? recommendationScore.userId.eq(userId)
                : recommendationScore.userId.isNull();
        return queryFactory
                .select(Projections.constructor(
                        PostingDeadline.class,
                        jobPosting.id,
                        company.name,
                        jobPosting.title,
                        jobPosting.deadline,
                        application.id,
                        application.status,
                        recommendationScore.recommended.coalesce(false)))
                .from(jobPosting)
                .join(jobPosting.company, company)
                .leftJoin(application)
                .on(application.posting.eq(jobPosting), application.userId.eq(userId))
                .leftJoin(recommendationScore)
                .on(recommendationScore.posting.eq(jobPosting), ownScore)
                .where(
                        visibleTo(userId),
                        jobPosting.deadline.between(from, to),
                        Expressions.anyOf(views.stream()
                                .map(view -> switch (view) {
                                    case SAVED -> application.isNotNull();
                                    case RECOMMENDED ->
                                        recommendationScore.recommended.isTrue().and(listed);
                                    case ALL -> listed;
                                })
                                .toArray(BooleanExpression[]::new)))
                .orderBy(jobPosting.id.asc())
                .fetch();
    }

    /** 공고들에 붙은 기술. 공고 수와 상관없이 한 번에 읽는다. */
    public List<JobPostingSkill> findSkills(List<JobPosting> postings) {
        return queryFactory
                .selectFrom(jobPostingSkill)
                .join(jobPostingSkill.skill, skill)
                .fetchJoin()
                .where(jobPostingSkill.posting.in(postings))
                .orderBy(skill.id.asc())
                .fetch();
    }

    /** 같은 조건 안의 값은 '또는', 다른 조건끼리는 '그리고'다. */
    private static BooleanBuilder filters(Long userId, PostingSearchRequest search, LocalDate today) {
        return new BooleanBuilder()
                .and(visibleTo(userId))
                .and(search.view() == PostingView.SAVED ? savedBy(userId) : notTakenDown())
                .and(search.hideClosed() ? stillOpen(today) : null)
                .and(matches(search.query()))
                .and(overlaps(search.careerRanges()))
                .and(search.regionIds().isEmpty() ? null : jobPosting.region.id.in(search.regionIds()))
                .and(search.jobCategories().isEmpty() ? null : jobPosting.jobCategory.in(search.jobCategories()))
                .and(hasAnySkill(search.skillIds()));
    }

    /** 회사 요청으로 내린 공고는 담은 사람의 SAVED 에만 남는다. */
    private static BooleanExpression notTakenDown() {
        return jobPosting.sourceUrl.startsWith("removed:").not();
    }

    private static BooleanExpression savedBy(Long userId) {
        return JPAExpressions.selectOne()
                .from(application)
                .where(application.posting.eq(jobPosting), application.userId.eq(userId))
                .exists();
    }

    /** 이 사용자가 공고들 가운데 담은 것. */
    public List<Application> findApplications(Long userId, List<JobPosting> postings) {
        return queryFactory
                .selectFrom(application)
                .where(application.userId.eq(userId), application.posting.in(postings))
                .fetch();
    }

    private static BooleanExpression stillOpen(LocalDate today) {
        return jobPosting
                .status
                .eq(PostingStatus.OPEN)
                .and(jobPosting.deadline.isNull().or(jobPosting.deadline.goe(today)));
    }

    /** 공고의 연차 구간이 고른 구간과 겹치는지. 연차가 없는 공고는 항상 보인다. */
    private static BooleanExpression overlaps(List<CareerRange> ranges) {
        if (ranges.isEmpty()) {
            return null;
        }
        BooleanExpression result = jobPosting.minCareerYears.isNull();
        for (CareerRange range : ranges) {
            BooleanExpression upTo = jobPosting.maxCareerYears.isNull().or(jobPosting.maxCareerYears.goe(range.min()));
            result = result.or(range.max() == null ? upTo : upTo.and(jobPosting.minCareerYears.loe(range.max())));
        }
        return result;
    }

    private static BooleanExpression hasAnySkill(List<Long> skillIds) {
        if (skillIds.isEmpty()) {
            return null;
        }
        return JPAExpressions.selectOne()
                .from(jobPostingSkill)
                .where(jobPostingSkill.posting.eq(jobPosting), jobPostingSkill.skill.id.in(skillIds))
                .exists();
    }

    /** 마감 빠른 순, 상시 채용은 뒤, 같으면 id 순에서 커서 다음에 오는 것. */
    private static BooleanExpression after(PostingCursor cursor) {
        if (cursor == null) {
            return null;
        }
        BooleanExpression laterId = jobPosting.id.gt(cursor.id());
        if (cursor.deadline() == null) {
            return jobPosting.deadline.isNull().and(laterId);
        }
        return jobPosting
                .deadline
                .gt(cursor.deadline())
                .or(jobPosting.deadline.eq(cursor.deadline()).and(laterId))
                .or(jobPosting.deadline.isNull());
    }

    /** 수집한 공고와 내가 가져온 공고만 보인다. */
    private static BooleanExpression visibleTo(Long userId) {
        BooleanExpression crawled = jobPosting.ownerUserId.isNull();
        return userId == null ? crawled : crawled.or(jobPosting.ownerUserId.eq(userId));
    }

    private static BooleanExpression matches(String query) {
        return query == null ? null : company.name.contains(query).or(jobPosting.title.contains(query));
    }
}
