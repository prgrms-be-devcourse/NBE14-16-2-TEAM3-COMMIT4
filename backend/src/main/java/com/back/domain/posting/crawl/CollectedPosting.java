package com.back.domain.posting.crawl;

import com.back.domain.reference.entity.Education;
import com.back.domain.reference.entity.JobCategory;
import java.time.LocalDate;

/**
 * 수집기가 읽어 온 사실 값.
 *
 * <p>본문, 요구 기술, 담당자 정보를 담는 칸은 일부러 두지 않았다. 이용약관이 없는 회사는 사실과 링크만 모으기 때문이다.
 *
 * @param regionName 지역 이름. 지역 표에 있는 이름일 때만 저장된다
 * @param experience 경력 조건 원문
 * @param deadline 마감일. 상시 채용이면 null
 * @param sourceUrl 원문 링크
 * @param jobCategory 직무. 수집처의 분류로 분명할 때만 넣고, 모르면 null
 * @param minEducation 지원할 수 있는 가장 낮은 학력. 수집처가 값으로 알려 줄 때만 넣고, 무관하거나 모르면 null
 * @param deadlineUnknown 마감일이 적혀 있을 수 있는데 확정하지 못했는지. 참이면 저장해 둔 마감일을 지우지 않는다
 */
public record CollectedPosting(
        String companyName,
        String title,
        String regionName,
        String experience,
        LocalDate deadline,
        String sourceUrl,
        JobCategory jobCategory,
        Education minEducation,
        boolean deadlineUnknown) {

    /** 마감일을 확정할 수 있는 수집처. */
    public CollectedPosting(
            String companyName,
            String title,
            String regionName,
            String experience,
            LocalDate deadline,
            String sourceUrl,
            JobCategory jobCategory,
            Education minEducation) {
        this(companyName, title, regionName, experience, deadline, sourceUrl, jobCategory, minEducation, false);
    }

    CollectedPosting withUnknownDeadline() {
        return new CollectedPosting(
                companyName, title, regionName, experience, null, sourceUrl, jobCategory, minEducation, true);
    }

    /** 학력을 알 수 없는 수집처. */
    public CollectedPosting(
            String companyName,
            String title,
            String regionName,
            String experience,
            LocalDate deadline,
            String sourceUrl,
            JobCategory jobCategory) {
        this(companyName, title, regionName, experience, deadline, sourceUrl, jobCategory, null);
    }

    /** 직무를 알 수 없는 수집처. */
    public CollectedPosting(
            String companyName,
            String title,
            String regionName,
            String experience,
            LocalDate deadline,
            String sourceUrl) {
        this(companyName, title, regionName, experience, deadline, sourceUrl, null);
    }
}
