package com.back.domain.posting.crawl;

import com.back.domain.posting.entity.Company;
import com.back.domain.posting.entity.JobPosting;
import com.back.domain.posting.repository.CompanyRepository;
import com.back.domain.posting.repository.JobPostingRepository;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 회사가 내려 달라고 한 수집 공고를 내린다. 여러 번 실행해도 결과가 같다. */
@Service
@RequiredArgsConstructor
public class TakedownService {

    static final String ANONYMOUS_COMPANY = "비공개";

    private final JobPostingRepository jobPostingRepository;
    private final CompanyRepository companyRepository;

    /**
     * 내림 처리 결과.
     *
     * @param deleted 담거나 분석한 사람이 없어 지운 공고 수
     * @param cleared 회사 이름과 제목만 남긴 공고 수
     */
    public record Result(int deleted, int cleared) {}

    /**
     * 그 회사의 수집 공고를 내린다. 담거나 분석한 사람이 없으면 지우고, 있으면 내용을 비운다.
     *
     * @param hideName 남기는 공고의 회사 이름까지 가릴지
     */
    @Transactional
    public Result takeDown(String companyName, boolean hideName) {
        List<JobPosting> postings = jobPostingRepository.findCrawledByCompanyNameForUpdate(companyName.strip());
        int deleted = 0;
        int cleared = 0;
        for (JobPosting posting : postings) {
            if (jobPostingRepository.countKeptByUsers(posting.getId()) == 0) {
                jobPostingRepository.delete(posting);
                deleted++;
                continue;
            }
            jobPostingRepository.deleteRecommendations(posting.getId());
            jobPostingRepository.deleteRequirements(posting.getId());
            jobPostingRepository.deleteSkills(posting.getId());
            posting.takeDown();
            if (hideName) {
                posting.hideCompanyName(anonymousCompany());
            }
            cleared++;
        }
        if (hideName) {
            // 이름이 회사 표에도 남지 않게 한다. 사용자가 가져온 공고가 쓰는 회사는 남는다.
            companyRepository.deleteUnusedByName(companyName.strip());
        }
        return new Result(deleted, cleared);
    }

    private Company anonymousCompany() {
        return companyRepository
                .findFirstByNameOrderById(ANONYMOUS_COMPANY)
                .orElseGet(() -> companyRepository.save(new Company(ANONYMOUS_COMPANY, null, null)));
    }
}
