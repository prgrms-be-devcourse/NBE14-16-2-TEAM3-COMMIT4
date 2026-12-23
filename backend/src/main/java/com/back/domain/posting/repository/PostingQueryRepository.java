package com.back.domain.posting.repository;

import static com.back.domain.posting.entity.QCompany.company;
import static com.back.domain.posting.entity.QJobPosting.jobPosting;
import static com.back.domain.reference.entity.QRegion.region;

import com.back.domain.posting.dto.PostingCursor;
import com.back.domain.posting.entity.JobPosting;
import com.querydsl.core.types.dsl.BooleanExpression;
import com.querydsl.jpa.impl.JPAQueryFactory;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Repository;

/** 공고 목록 조회. */
@Repository
@RequiredArgsConstructor
public class PostingQueryRepository {

    private final JPAQueryFactory queryFactory;

    public List<JobPosting> findPage(Long userId, String query, PostingCursor cursor, int limit) {
        return queryFactory
                .selectFrom(jobPosting)
                .join(jobPosting.company, company)
                .fetchJoin()
                .leftJoin(jobPosting.region, region)
                .fetchJoin()
                .where(visibleTo(userId), matches(query), after(cursor))
                .orderBy(jobPosting.deadline.asc().nullsLast(), jobPosting.id.asc())
                .limit(limit)
                .fetch();
    }

    public long count(Long userId, String query) {
        return queryFactory
                .select(jobPosting.count())
                .from(jobPosting)
                .join(jobPosting.company, company)
                .where(visibleTo(userId), matches(query))
                .fetchOne();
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
        return query == null ? null : company.name.contains(query);
    }
}
