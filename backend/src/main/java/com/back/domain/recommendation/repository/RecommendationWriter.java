package com.back.domain.recommendation.repository;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * 추천 점수를 여러 줄씩 쓴다. 회원 한 명이 수천 줄이라 JPA(줄마다 조회)를 쓰지 않고, 여러 줄을 한 문장에 담는다.
 *
 * <p>어느 문장도 알림을 보낸 시각(notified_at)은 건드리지 않는다.
 */
@Repository
@RequiredArgsConstructor
public class RecommendationWriter {

    private final JdbcTemplate jdbc;

    public record ScoreRow(
            long postingId,
            BigDecimal required,
            BigDecimal preferred,
            BigDecimal talent,
            BigDecimal total,
            boolean recommended) {}

    /** foundInDocType 은 못 찾았거나 프로필에서만 맞았으면 null */
    public record MatchRow(long postingId, long requirementId, boolean matched, String foundInDocType) {}

    /** 회원 행을 트랜잭션이 끝날 때까지 잠근다. 같은 회원의 계산이 한 줄로 선다. 탈퇴해서 없으면 false. */
    public boolean lockUser(long userId) {
        return !jdbc.queryForList("select id from users where id = ? for update", Long.class, userId)
                .isEmpty();
    }

    public void upsertScores(long userId, List<ScoreRow> rows, LocalDateTime calculatedAt) {
        if (rows.isEmpty()) {
            return;
        }
        List<Object> args = new ArrayList<>();
        for (ScoreRow row : rows) {
            Collections.addAll(
                    args,
                    userId,
                    row.postingId(),
                    row.required(),
                    row.preferred(),
                    row.talent(),
                    row.total(),
                    row.recommended(),
                    Timestamp.valueOf(calculatedAt));
        }
        jdbc.update(
                "insert into recommendation_scores (user_id, posting_id, required_score, preferred_score,"
                        + " talent_score, total_score, is_recommended, calculated_at) values "
                        + repeat("(?, ?, ?, ?, ?, ?, ?, ?)", rows.size())
                        + " as fresh on duplicate key update required_score = fresh.required_score,"
                        + " preferred_score = fresh.preferred_score, talent_score = fresh.talent_score,"
                        + " total_score = fresh.total_score, is_recommended = fresh.is_recommended,"
                        + " calculated_at = fresh.calculated_at",
                args.toArray());
    }

    /** 이미 있는 줄의 점수를 비우고 추천에서 뺀다. 줄이 없으면 만들지 않는다. */
    public void clearScores(long userId, Collection<Long> postingIds, LocalDateTime calculatedAt) {
        if (postingIds.isEmpty()) {
            return;
        }
        List<Object> args = new ArrayList<>();
        args.add(Timestamp.valueOf(calculatedAt));
        args.add(userId);
        args.addAll(postingIds);
        jdbc.update(
                "update recommendation_scores set required_score = null, preferred_score = null, talent_score = null,"
                        + " total_score = null, is_recommended = false, calculated_at = ?"
                        + " where user_id = ? and posting_id in (" + repeat("?", postingIds.size()) + ")",
                args.toArray());
    }

    /** 이 공고들의 요건별 결과를 새 것으로 바꾼다. 점수 줄이 먼저 있어야 한다. */
    public void replaceMatches(long userId, Collection<Long> postingIds, List<MatchRow> rows) {
        if (postingIds.isEmpty()) {
            return;
        }
        List<Object> ids = new ArrayList<>();
        ids.add(userId);
        ids.addAll(postingIds);
        jdbc.update(
                "delete from recommendation_matches where user_id = ? and posting_id in ("
                        + repeat("?", postingIds.size()) + ")",
                ids.toArray());
        if (rows.isEmpty()) {
            return;
        }
        List<Object> args = new ArrayList<>();
        for (MatchRow row : rows) {
            Collections.addAll(args, userId, row.postingId(), row.requirementId(), row.matched(), row.foundInDocType());
        }
        jdbc.update(
                "insert into recommendation_matches (user_id, posting_id, requirement_id, matched, found_in_doc_type)"
                        + " values " + repeat("(?, ?, ?, ?, ?)", rows.size()),
                args.toArray());
    }

    private static String repeat(String part, int count) {
        return String.join(", ", Collections.nCopies(count, part));
    }
}
