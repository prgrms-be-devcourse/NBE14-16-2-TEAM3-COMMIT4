package com.back.domain.recommendation.repository;

import java.sql.Date;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** 아침 추천 알림이 읽고 쓰는 것. */
@Repository
@RequiredArgsConstructor
public class RecommendationNoticeRepository {

    private final JdbcTemplate jdbc;

    public record Candidate(long postingId, String companyName) {}

    // 알릴 수 있는 공고: 회원이 직접 가져온 공고가 아니고, 접수 중이고 원문이 남아 있다. ? 는 오늘 날짜다
    private static final String OPEN_POSTING = "j.owner_user_id is null and j.status = 'OPEN'"
            + " and j.source_removed_at is null and (j.deadline is null or j.deadline >= ?)";

    /** 뽑을 때의 공고. updatedAt 이 그 뒤에 바뀌었는지 보는 공고 버전이다. */
    public record NewPosting(long id, LocalDateTime updatedAt) {}

    /** 아직 처리하지 않은 새 공고. */
    public List<NewPosting> findNewPostings(LocalDate today) {
        return jdbc.query(
                "select j.id, j.updated_at from job_postings j where j.requirement_status = 'DONE'"
                        + " and j.recommend_notified_at is null and " + OPEN_POSTING,
                (row, number) -> new NewPosting(row.getLong(1), row.getObject(2, LocalDateTime.class)),
                Date.valueOf(today));
    }

    /** 이 공고들 가운데 추천 점수 줄이 있는 회원. */
    public List<Long> findUserIds(List<Long> postingIds) {
        return jdbc.queryForList(
                "select distinct user_id from recommendation_scores where is_recommended and posting_id in ("
                        + marks(postingIds.size()) + ")",
                Long.class,
                postingIds.toArray());
    }

    /** 이 회원이 다 채운 뒤에 올라왔고 아직 알리지 않은 추천 공고. */
    public List<Candidate> findCandidates(long userId, List<Long> postingIds, LocalDate today) {
        List<Object> args = new ArrayList<>();
        args.add(userId);
        args.addAll(postingIds);
        args.add(Date.valueOf(today));
        return jdbc.query(
                "select s.posting_id, c.name from recommendation_scores s"
                        + " join job_postings j on j.id = s.posting_id join companies c on c.id = j.company_id"
                        + " join career_profiles p on p.user_id = s.user_id and j.first_collected_at >= p.filled_at"
                        + " where s.user_id = ? and s.is_recommended and s.total_score is not null"
                        + " and s.notified_at is null and s.posting_id in (" + marks(postingIds.size()) + ") and "
                        + OPEN_POSTING
                        + " order by s.total_score desc, s.posting_id",
                (row, number) -> new Candidate(row.getLong(1), row.getString(2)),
                args.toArray());
    }

    /**
     * 다음부터 새 공고로 보지 않는다. 뽑은 뒤에 요건을 다시 정리하는 등 바뀐 공고는 남겨 다음 실행에서 다시 본다. 공고를 고친 시각은 그대로 둔다.
     */
    public void markProcessed(List<NewPosting> postings, LocalDateTime now) {
        jdbc.batchUpdate(
                "update job_postings set recommend_notified_at = ?, updated_at = updated_at"
                        + " where id = ? and updated_at = ? and requirement_status = 'DONE'",
                postings.stream()
                        .map(posting -> new Object[] {now, posting.id(), posting.updatedAt()})
                        .toList());
    }

    public void markNotified(long userId, List<Long> postingIds, LocalDateTime now) {
        List<Object> args = new ArrayList<>();
        args.add(Timestamp.valueOf(now));
        args.add(userId);
        args.addAll(postingIds);
        jdbc.update(
                "update recommendation_scores set notified_at = ? where user_id = ? and posting_id in ("
                        + marks(postingIds.size()) + ")",
                args.toArray());
    }

    private static String marks(int count) {
        return String.join(", ", Collections.nCopies(count, "?"));
    }
}
