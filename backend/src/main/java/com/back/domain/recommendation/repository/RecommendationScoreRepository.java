package com.back.domain.recommendation.repository;

import com.back.domain.posting.entity.JobPosting;
import com.back.domain.recommendation.entity.RecommendationScore;
import com.back.domain.recommendation.entity.RecommendationScoreId;
import java.util.Collection;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface RecommendationScoreRepository extends JpaRepository<RecommendationScore, RecommendationScoreId> {

    /** 이 공고들 가운데 점수가 있는 줄. */
    List<RecommendationScore> findByUserIdAndPostingInAndTotalScoreIsNotNull(
            long userId, Collection<JobPosting> postings);

    @Query("select s.posting.id from RecommendationScore s where s.userId = :userId")
    List<Long> findPostingIds(long userId);

    /** 이 공고를 계산할 회원: 공고가 열려 있고 프로필과 베이스 이력서가 있거나 이미 줄이 있는 회원. 가져온 공고는 주인만이다. */
    @Query(value = """
            select p.user_id from career_profiles p
            join base_documents b on b.user_id = p.user_id and b.doc_type = 'RESUME'
            join job_postings j on j.id = :postingId
                and (j.owner_user_id is null or j.owner_user_id = p.user_id) and j.status = 'OPEN'
            union
            select user_id from recommendation_scores where posting_id = :postingId
            """, nativeQuery = true)
    List<Long> findUserIdsToCalculate(long postingId);

    /** 프로필과 베이스 이력서가 있거나 이미 줄이 있는 회원. */
    @Query(value = """
            select p.user_id from career_profiles p
            join base_documents b on b.user_id = p.user_id and b.doc_type = 'RESUME'
            union
            select user_id from recommendation_scores
            """, nativeQuery = true)
    List<Long> findAllUserIdsToCalculate();
}
