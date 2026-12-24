package com.back.domain.posting.crawl;

import static org.assertj.core.api.Assertions.assertThat;

import com.back.domain.posting.entity.Company;
import com.back.domain.posting.repository.JobPostingRepository;
import com.back.support.IntegrationTest;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.annotation.Transactional;

@IntegrationTest
@Transactional
class PostingSaverCompanyTest {

    @Autowired
    private PostingSaver saver;

    @Autowired
    private JobPostingRepository postingRepository;

    @Autowired
    private EntityManager em;

    @Test
    @DisplayName("대소문자만 다른 회사 줄은 쓰지 않고 수집한 표기로 만든다")
    void keepsCollectedSpelling() {
        Company typed = new Company("standAlone Labs", null, null);
        em.persist(typed);

        save("StandAlone Labs", "https://company-case.example/jobs/1");
        save("StandAlone Labs", "https://company-case.example/jobs/2");

        Company first = companyOf("https://company-case.example/jobs/1");
        assertThat(first.getName()).isEqualTo("StandAlone Labs");
        assertThat(companyOf("https://company-case.example/jobs/2").getId()).isEqualTo(first.getId());
    }

    private void save(String companyName, String url) {
        saver.save(new CollectedPosting(companyName, "백엔드 개발자", null, null, null, url));
    }

    private Company companyOf(String url) {
        return postingRepository
                .findByOwnerUserIdIsNullAndSourceUrl(url)
                .orElseThrow()
                .getCompany();
    }
}
