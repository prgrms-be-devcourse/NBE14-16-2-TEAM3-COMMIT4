package com.back.domain.recommendation.entity;

import com.back.domain.document.entity.DocType;
import com.back.domain.posting.entity.PostingRequirement;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/**
 * 추천 점수에서 요건 하나가 맞았는지.
 *
 * <p>같은 사용자와 공고의 점수(RecommendationScore)가 먼저 저장돼 있어야 한다. 점수를 지우면 DB 가 함께 지운다.
 */
@Getter
@Entity
@Table(name = "recommendation_matches")
@IdClass(RecommendationMatchId.class)
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class RecommendationMatch {

    @Id
    @Column(name = "user_id", nullable = false)
    private Long userId;

    @Id
    @Column(name = "posting_id", nullable = false)
    private Long postingId;

    @Id
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "requirement_id", nullable = false)
    private PostingRequirement requirement;

    @Column(name = "matched", nullable = false)
    private boolean matched;

    /** 어느 베이스 문서에서 찾았는지. ETC 는 DB 가 막는다. */
    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "found_in_doc_type", length = 15)
    private DocType foundInDocType;

    public RecommendationMatch(
            RecommendationScore score, PostingRequirement requirement, boolean matched, DocType foundInDocType) {
        if (!requirement.belongsTo(score.getPosting())) {
            throw new IllegalArgumentException("같은 공고의 요건만 추천 점수에 이을 수 있습니다.");
        }
        this.userId = score.getUserId();
        this.postingId = score.getPosting().getId();
        this.requirement = requirement;
        this.matched = matched;
        this.foundInDocType = foundInDocType;
    }
}
