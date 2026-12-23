package com.back.domain.posting.entity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.back.domain.posting.repository.JobPostingRepository;
import com.back.domain.posting.repository.JobPostingSkillRepository;
import com.back.domain.posting.repository.PostingRequirementRepository;
import com.back.domain.posting.repository.PostingRequirementSkillRepository;
import com.back.domain.reference.entity.Education;
import com.back.domain.reference.entity.JobCategory;
import com.back.domain.reference.entity.Region;
import com.back.domain.reference.entity.Skill;
import com.back.domain.reference.entity.TalentTag;
import com.back.domain.reference.repository.SkillRepository;
import com.back.support.IntegrationTest;
import com.back.support.PostingFixture;
import jakarta.persistence.EntityManager;
import java.time.LocalDate;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

/** 공고와 요건 엔티티가 실제 MySQL 의 테이블, 규칙과 맞는지 확인한다. */
@IntegrationTest
@Transactional
class JobPostingTest {

    private static final String URL = "https://example.com/jobs/1";

    @Autowired
    private JobPostingRepository jobPostingRepository;

    @Autowired
    private JobPostingSkillRepository jobPostingSkillRepository;

    @Autowired
    private PostingRequirementRepository postingRequirementRepository;

    @Autowired
    private PostingRequirementSkillRepository postingRequirementSkillRepository;

    @Autowired
    private SkillRepository skillRepository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private EntityManager em;

    private Company company;

    @BeforeEach
    void setUp() {
        company = PostingFixture.company(em);
    }

    @Test
    @DisplayName("수집한 공고를 저장하고 모든 칸을 다시 읽는다")
    void saveAndRead() {
        Region region = new Region("테스트지역");
        em.persist(region);
        PostingContent content = new PostingContent(
                "백엔드 개발자",
                JobCategory.BACKEND,
                "3~5년",
                3,
                5,
                LocalDate.of(2027, 1, 31),
                region,
                "본문".repeat(40_000), // TEXT(64KB)를 넘는 길이
                "a".repeat(64));

        JobPosting saved = jobPostingRepository.save(JobPosting.crawled(company, URL, content));
        em.flush();
        em.clear();

        JobPosting found = jobPostingRepository.findById(saved.getId()).orElseThrow();
        assertThat(found.getOwnerUserId()).isNull();
        assertThat(found.getSourceType()).isEqualTo(SourceType.CRAWLED);
        assertThat(found.getCompany().getName()).isEqualTo("테스트회사");
        assertThat(found.getSourceUrl()).isEqualTo(URL);
        assertThat(found.getTitle()).isEqualTo("백엔드 개발자");
        assertThat(found.getJobCategory()).isEqualTo(JobCategory.BACKEND);
        assertThat(found.getExperience()).isEqualTo("3~5년");
        assertThat(found.getMinCareerYears()).isEqualTo(3);
        assertThat(found.getMaxCareerYears()).isEqualTo(5);
        assertThat(found.getDeadline()).isEqualTo(LocalDate.of(2027, 1, 31));
        assertThat(found.getRegion().getName()).isEqualTo("테스트지역");
        assertThat(found.getDescription()).hasSize(80_000);
        assertThat(found.getContentHash()).isEqualTo("a".repeat(64));
        assertThat(found.getStatus()).isEqualTo(PostingStatus.OPEN);
        assertThat(found.getRequirementStatus()).isEqualTo(RequirementStatus.PENDING);
        assertThat(found.getSourceRemovedAt()).isNull();
        assertThat(found.getFirstCollectedAt()).isNotNull();
        assertThat(found.getUpdatedAt()).isNotNull();
    }

    @Test
    @DisplayName("본문 없이 사실과 링크만 있는 공고도 저장된다")
    void saveWithoutDescription() {
        JobPosting saved =
                jobPostingRepository.save(JobPosting.crawled(company, URL, PostingFixture.content(null, null)));
        em.flush();
        em.clear();

        JobPosting found = jobPostingRepository.findById(saved.getId()).orElseThrow();
        assertThat(found.getDescription()).isNull();
    }

    @ParameterizedTest
    @CsvSource({",", "0,0", "0,", "0,5", "3,"})
    @DisplayName("정해진 경력 연차 모양은 저장된다: 정보 없음, 신입, 신입·경력, 5년 이하, 3년 이상")
    void validCareerYears(Integer min, Integer max) {
        assertThatCode(() -> jobPostingRepository.saveAndFlush(
                        JobPosting.crawled(company, URL, PostingFixture.content(min, max))))
                .doesNotThrowAnyException();
    }

    @ParameterizedTest
    @CsvSource({",5", "5,3", "-1,", "0,61"})
    @DisplayName("상한만 있거나 범위를 벗어난 경력 연차는 저장되지 않는다")
    void invalidCareerYears(Integer min, Integer max) {
        assertThatThrownBy(() -> jobPostingRepository.saveAndFlush(
                        JobPosting.crawled(company, URL, PostingFixture.content(min, max))))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    @DisplayName("수집한 공고끼리는 같은 주소를 두 번 넣을 수 없다")
    void duplicateCrawledUrlIsRejected() {
        jobPostingRepository.saveAndFlush(JobPosting.crawled(company, URL, PostingFixture.content(3, null)));

        assertThatThrownBy(() -> jobPostingRepository.saveAndFlush(
                        JobPosting.crawled(company, URL, PostingFixture.content(3, null))))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    @DisplayName("가져온 공고는 사람마다 같은 주소를 가질 수 있고, 한 사람이 두 번 가져올 수는 없다")
    void importedUrlIsUniquePerUser() {
        Long first = PostingFixture.insertUser(jdbcTemplate, "posting-1@example.com");
        Long second = PostingFixture.insertUser(jdbcTemplate, "posting-2@example.com");
        PostingContent content = PostingFixture.content(3, null);

        JobPosting saved = jobPostingRepository.saveAndFlush(JobPosting.importedBy(first, company, URL, content));
        jobPostingRepository.saveAndFlush(JobPosting.importedBy(second, company, URL, content));

        assertThat(saved.getSourceType()).isEqualTo(SourceType.USER);
        assertThat(saved.getOwnerUserId()).isEqualTo(first);
        assertThatThrownBy(() -> jobPostingRepository.saveAndFlush(JobPosting.importedBy(first, company, URL, content)))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    @DisplayName("가져온 공고는 가져온 사용자 없이 만들 수 없다")
    void importedWithoutOwnerIsRejected() {
        assertThatThrownBy(() -> JobPosting.importedBy(null, company, URL, PostingFixture.content(3, null)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("공고의 기술과 요건을 저장하고 기본 키로 다시 읽는다")
    void skillsAndRequirements() {
        JobPosting posting =
                jobPostingRepository.save(JobPosting.crawled(company, URL, PostingFixture.content(3, null)));
        Skill skill = skillRepository.save(new Skill("테스트기술"));
        TalentTag tag = new TalentTag("테스트꼬리표");
        em.persist(tag);
        jobPostingSkillRepository.save(new JobPostingSkill(posting, skill));
        PostingRequirement requirement = postingRequirementRepository.save(new PostingRequirement(
                posting, RequirementKind.TALENT, "협업", tag, MatchMode.ANY, 3, Education.BACHELOR, 2));
        postingRequirementSkillRepository.save(new PostingRequirementSkill(requirement, skill));
        em.flush();
        em.clear();

        JobPostingSkill postingSkill = jobPostingSkillRepository
                .findById(new JobPostingSkillId(posting.getId(), skill.getId()))
                .orElseThrow();
        assertThat(postingSkill.getSkill().getName()).isEqualTo("테스트기술");
        PostingRequirement found =
                postingRequirementRepository.findById(requirement.getId()).orElseThrow();
        assertThat(found.getPosting().getId()).isEqualTo(posting.getId());
        assertThat(found.getKind()).isEqualTo(RequirementKind.TALENT);
        assertThat(found.getContent()).isEqualTo("협업");
        assertThat(found.getTalentTag().getName()).isEqualTo("테스트꼬리표");
        assertThat(found.getMatchMode()).isEqualTo(MatchMode.ANY);
        assertThat(found.getMinCareerYears()).isEqualTo(3);
        assertThat(found.getMinEducation()).isEqualTo(Education.BACHELOR);
        assertThat(found.getSortOrder()).isEqualTo(2);
        assertThat(postingRequirementSkillRepository.findById(
                        new PostingRequirementSkillId(requirement.getId(), skill.getId())))
                .isPresent();
    }

    @Test
    @DisplayName("공고를 지우면 기술과 요건도 DB 가 함께 지운다")
    void deletingPostingDeletesChildren() {
        JobPosting posting =
                jobPostingRepository.save(JobPosting.crawled(company, URL, PostingFixture.content(3, null)));
        Skill skill = skillRepository.save(new Skill("테스트기술"));
        jobPostingSkillRepository.save(new JobPostingSkill(posting, skill));
        PostingRequirement requirement = PostingFixture.requirement(em, posting);
        em.flush();
        em.clear();

        jobPostingRepository.deleteById(posting.getId());
        em.flush();
        em.clear();

        assertThat(jobPostingSkillRepository.findById(new JobPostingSkillId(posting.getId(), skill.getId())))
                .isEmpty();
        assertThat(postingRequirementRepository.findById(requirement.getId())).isEmpty();
        assertThat(skillRepository.findById(skill.getId())).isPresent();
    }
}
