package com.back.domain.analysis.entity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.back.domain.analysis.repository.TailoredAnalysisDocumentRepository;
import com.back.domain.analysis.repository.TailoredAnalysisItemRepository;
import com.back.domain.analysis.repository.TailoredAnalysisRepository;
import com.back.domain.document.entity.DocType;
import com.back.domain.document.entity.StoredFile;
import com.back.domain.posting.entity.JobPosting;
import com.back.domain.posting.entity.PostingRequirement;
import com.back.domain.posting.entity.RequirementKind;
import com.back.support.IntegrationTest;
import com.back.support.PostingFixture;
import jakarta.persistence.EntityManager;
import java.math.BigDecimal;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

/** 맞춤 분석 엔티티가 실제 MySQL 의 테이블과 맞는지 확인한다. */
@IntegrationTest
@Transactional
class TailoredAnalysisTest {

    private static final String BUNDLE_KEY = "b".repeat(64);

    @Autowired
    private TailoredAnalysisRepository analysisRepository;

    @Autowired
    private TailoredAnalysisDocumentRepository documentRepository;

    @Autowired
    private TailoredAnalysisItemRepository itemRepository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private EntityManager em;

    private Long userId;
    private JobPosting posting;

    @BeforeEach
    void setUp() {
        userId = PostingFixture.insertUser(jdbcTemplate, "analysis@example.com");
        posting = PostingFixture.posting(em);
    }

    @Test
    @DisplayName("끝난 분석을 문서, 요건별 결과와 함께 저장하고 다시 읽는다")
    void saveAndReadDone() {
        TailoredAnalysis analysis = analysisRepository.save(done());
        StoredFile file = StoredFile.extracted(userId, "analysis-key", "resume.pdf", 1024, "application/pdf", "글자");
        em.persist(file);
        documentRepository.save(new TailoredAnalysisDocument(analysis, DocType.RESUME, file.getId(), "이력서 v3"));
        PostingRequirement requirement = PostingFixture.requirement(em, posting);
        TailoredAnalysisItem item = itemRepository.save(item(analysis, requirement));
        em.flush();
        em.clear();

        TailoredAnalysis found = analysisRepository.findById(analysis.getId()).orElseThrow();
        assertThat(found.getUserId()).isEqualTo(userId);
        assertThat(found.getPosting().getId()).isEqualTo(posting.getId());
        assertThat(found.getApplicationId()).isNull();
        assertThat(found.getBundleKey()).isEqualTo(BUNDLE_KEY);
        assertThat(found.getStatus()).isEqualTo(AnalysisStatus.DONE);
        assertThat(found.getRequiredMatchRate()).isEqualByComparingTo("66.67");
        assertThat(found.getVerdict()).isEqualTo(AnalysisVerdict.ALMOST);
        assertThat(found.getUnavailableReason()).isNull();
        assertThat(found.getCreatedAt()).isNotNull();

        TailoredAnalysisDocument document = documentRepository
                .findById(new TailoredAnalysisDocumentId(analysis.getId(), DocType.RESUME))
                .orElseThrow();
        assertThat(document.getStoredFileId()).isEqualTo(file.getId());
        assertThat(document.getVersionLabel()).isEqualTo("이력서 v3");

        TailoredAnalysisItem foundItem = itemRepository.findById(item.getId()).orElseThrow();
        assertThat(foundItem.getAnalysis().getId()).isEqualTo(analysis.getId());
        assertThat(foundItem.getRequirement().getId()).isEqualTo(requirement.getId());
        assertThat(foundItem.getRequirementKind()).isEqualTo(RequirementKind.REQUIRED);
        assertThat(foundItem.getResult()).isEqualTo(AnalysisItemResult.NEEDS_CHECK);
        assertThat(foundItem.getPostingQuote()).isEqualTo("재무제표 작성 경험");
        assertThat(foundItem.getDocumentQuote()).isEqualTo("월 결산과 재무제표 작성");
        assertThat(foundItem.getEvidenceDocType()).isEqualTo(DocType.RESUME);
        assertThat(foundItem.getSuggestion()).isEqualTo("기간을 적어 보세요");
        assertThat(foundItem.getSuggestDocType()).isEqualTo(DocType.PORTFOLIO);
    }

    @Test
    @DisplayName("분석할 수 없었던 것은 까닭만 있고 일치율과 판단은 비어 있다")
    void saveAndReadUnavailable() {
        TailoredAnalysis saved = analysisRepository.save(
                TailoredAnalysis.unavailable(userId, posting, null, BUNDLE_KEY, "공고 요건을 읽지 못했습니다."));
        em.flush();
        em.clear();

        TailoredAnalysis found = analysisRepository.findById(saved.getId()).orElseThrow();
        assertThat(found.getStatus()).isEqualTo(AnalysisStatus.UNAVAILABLE);
        assertThat(found.getUnavailableReason()).isEqualTo("공고 요건을 읽지 못했습니다.");
        assertThat(found.getRequiredMatchRate()).isNull();
        assertThat(found.getVerdict()).isNull();
    }

    @Test
    @DisplayName("공고 요건을 지워도 분석 결과와 공고 원문은 남는다")
    void deletingRequirementKeepsItem() {
        TailoredAnalysis analysis = analysisRepository.save(done());
        PostingRequirement requirement = PostingFixture.requirement(em, posting);
        TailoredAnalysisItem item = itemRepository.save(item(analysis, requirement));
        em.flush();
        em.clear();

        jdbcTemplate.update("delete from posting_requirements where id = ?", requirement.getId());

        TailoredAnalysisItem found = itemRepository.findById(item.getId()).orElseThrow();
        assertThat(found.getRequirement()).isNull();
        assertThat(found.getRequirementKind()).isEqualTo(RequirementKind.REQUIRED);
        assertThat(found.getPostingQuote()).isEqualTo("재무제표 작성 경험");
    }

    @Test
    @DisplayName("다른 공고의 요건은 이을 수 없다")
    void requirementOfOtherPostingIsRejected() {
        TailoredAnalysis analysis = analysisRepository.save(done());
        JobPosting other = PostingFixture.posting(em, "https://example.com/jobs/2");
        PostingRequirement requirement = PostingFixture.requirement(em, other);

        assertThatThrownBy(() -> item(analysis, requirement)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("근거 문서와 고칠 문서에 ETC 를 넣을 수 없고, 비워 둘 수는 있다")
    void etcDocTypeIsRejected() {
        TailoredAnalysis analysis = analysisRepository.save(done());
        PostingRequirement requirement = PostingFixture.requirement(em, posting);

        assertThatThrownBy(() -> item(analysis, requirement, DocType.ETC, null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> item(analysis, requirement, null, DocType.ETC))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(item(analysis, requirement, null, null).getEvidenceDocType()).isNull();
    }

    private TailoredAnalysisItem item(
            TailoredAnalysis analysis, PostingRequirement requirement, DocType evidence, DocType suggest) {
        return new TailoredAnalysisItem(
                analysis, requirement, AnalysisItemResult.NOT_FOUND, null, null, evidence, null, suggest);
    }

    private TailoredAnalysis done() {
        return TailoredAnalysis.done(
                userId, posting, null, BUNDLE_KEY, new BigDecimal("66.67"), AnalysisVerdict.ALMOST);
    }

    private TailoredAnalysisItem item(TailoredAnalysis analysis, PostingRequirement requirement) {
        return new TailoredAnalysisItem(
                analysis,
                requirement,
                AnalysisItemResult.NEEDS_CHECK,
                "재무제표 작성 경험",
                "월 결산과 재무제표 작성",
                DocType.RESUME,
                "기간을 적어 보세요",
                DocType.PORTFOLIO);
    }
}
