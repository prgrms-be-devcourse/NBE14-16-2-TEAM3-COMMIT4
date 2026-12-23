package com.back.domain.posting.entity;

import com.back.domain.reference.entity.JobCategory;
import com.back.domain.reference.entity.Region;
import java.time.LocalDate;

/**
 * 공고에서 읽은 내용. 공고를 만들 때 한 묶음으로 넘긴다.
 *
 * @param experience 경력 조건 원문. 화면에 그대로 보여 준다
 * @param minCareerYears 경력 하한. 경력 무관이거나 정보가 없으면 상한과 함께 null, 신입은 0
 * @param maxCareerYears 경력 상한. null 이면 상한 없음. "5년 이하"는 하한 0, 상한 5 로 넣는다(상한만 있으면 DB 가 막는다)
 * @param deadline 마감일. null 이면 상시 채용
 * @param description 본문. 본문을 저장하지 않는 회사의 공고는 null
 * @param contentHash 다시 수집했을 때 바뀌었는지 비교하는 SHA-256 값
 */
public record PostingContent(
        String title,
        JobCategory jobCategory,
        String experience,
        Integer minCareerYears,
        Integer maxCareerYears,
        LocalDate deadline,
        Region region,
        String description,
        String contentHash) {}
