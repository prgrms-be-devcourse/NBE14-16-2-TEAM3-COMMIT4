package com.back.domain.recommendation.entity;

import com.back.domain.posting.entity.JobPosting;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.PostLoad;
import jakarta.persistence.PostPersist;
import jakarta.persistence.Table;
import jakarta.persistence.Transient;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.springframework.data.domain.Persistable;

/**
 * 사용자와 공고 하나의 추천 점수. 둘의 조합마다 한 줄뿐이다.
 *
 * <p>다시 계산할 때는 새로 만들어 저장하지 말고, 읽어 온 줄에 recalculate 를 부른다. 이미 있는 줄을 새로 만들어 저장하면 기본 키 중복으로
 * 실패한다. 덮어쓰면 알림을 보낸 시각(notifiedAt)이 지워져 같은 공고를 또 알리게 되기 때문이다.
 *
 * <p>키를 직접 넣는 엔티티는 그대로 두면 save() 가 새것인지 알지 못해 덮어쓰므로(merge), Persistable 로 직접 알려 준다.
 */
@Getter
@Entity
@Table(name = "recommendation_scores")
@IdClass(RecommendationScoreId.class)
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class RecommendationScore implements Persistable<RecommendationScoreId> {

    // users 는 다른 담당의 테이블이라 엔티티 대신 id 값만 들고 있는다.
    @Id
    @Column(name = "user_id", nullable = false)
    private Long userId;

    @Id
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "posting_id", nullable = false)
    private JobPosting posting;

    /** 필수 요건 점수. 60점 만점. */
    @Column(name = "required_score", nullable = false, precision = 5, scale = 2)
    private BigDecimal requiredScore;

    /** 우대사항 점수. 25점 만점. */
    @Column(name = "preferred_score", nullable = false, precision = 5, scale = 2)
    private BigDecimal preferredScore;

    /** 인재상 점수. 15점 만점. */
    @Column(name = "talent_score", nullable = false, precision = 5, scale = 2)
    private BigDecimal talentScore;

    @Column(name = "total_score", nullable = false, precision = 5, scale = 2)
    private BigDecimal totalScore;

    @Column(name = "is_recommended", nullable = false)
    private boolean recommended;

    @Column(name = "calculated_at", nullable = false)
    private LocalDateTime calculatedAt;

    /** 추천 알림을 보낸 시각. 아직 안 보냈으면 null. */
    @Column(name = "notified_at")
    private LocalDateTime notifiedAt;

    /** DB 에서 읽었거나 저장한 뒤에는 거짓이다. */
    @Transient
    private boolean isNew = true;

    public RecommendationScore(
            Long userId,
            JobPosting posting,
            BigDecimal requiredScore,
            BigDecimal preferredScore,
            BigDecimal talentScore,
            BigDecimal totalScore,
            boolean recommended,
            LocalDateTime calculatedAt) {
        this.userId = userId;
        this.posting = posting;
        this.requiredScore = requiredScore;
        this.preferredScore = preferredScore;
        this.talentScore = talentScore;
        this.totalScore = totalScore;
        this.recommended = recommended;
        this.calculatedAt = calculatedAt;
    }

    @Override
    public RecommendationScoreId getId() {
        return new RecommendationScoreId(userId, posting.getId());
    }

    @Override
    public boolean isNew() {
        return isNew;
    }

    @PostLoad
    @PostPersist
    private void markSaved() {
        this.isNew = false;
    }

    /** 점수를 다시 계산한 값으로 바꾼다. 알림을 보낸 시각은 그대로 둔다. */
    public void recalculate(
            BigDecimal requiredScore,
            BigDecimal preferredScore,
            BigDecimal talentScore,
            BigDecimal totalScore,
            boolean recommended,
            LocalDateTime calculatedAt) {
        this.requiredScore = requiredScore;
        this.preferredScore = preferredScore;
        this.talentScore = talentScore;
        this.totalScore = totalScore;
        this.recommended = recommended;
        this.calculatedAt = calculatedAt;
    }
}
