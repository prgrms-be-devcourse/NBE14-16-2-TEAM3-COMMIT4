package com.back.domain.application.repository;

import static com.back.domain.application.entity.QApplication.application;
import static com.back.domain.posting.entity.QCompany.company;
import static com.back.domain.posting.entity.QJobPosting.jobPosting;

import com.back.domain.application.entity.Application;
import com.back.domain.application.entity.ApplicationStatus;
import com.querydsl.jpa.impl.JPAQueryFactory;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Repository;

@Repository
@RequiredArgsConstructor
public class ApplicationQueryRepository {

    private final JPAQueryFactory queryFactory;

    public List<Application> findPage(Long userId, ApplicationStatus status, Long cursor, int limit) {
        return queryFactory
                .selectFrom(application)
                .join(application.posting, jobPosting)
                .fetchJoin()
                .join(jobPosting.company, company)
                .fetchJoin()
                .where(
                        application.userId.eq(userId),
                        status == null ? null : application.status.eq(status),
                        cursor == null ? null : application.id.lt(cursor))
                .orderBy(application.id.desc())
                .limit(limit)
                .fetch();
    }
}
