package com.back.domain.reference.service;

import com.back.domain.reference.dto.ReferenceResponse;
import com.back.domain.reference.dto.SkillResponse;
import com.back.domain.reference.repository.RegionRepository;
import com.back.domain.reference.repository.SkillRepository;
import com.back.domain.reference.repository.TalentTagRepository;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 공고 필터와 커리어 프로필에서 고를 보기(스킬, 지역, 인재상 꼬리표)를 읽는다. */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class ReferenceService {

    // 지역과 꼬리표는 처음 값을 넣은 순서대로 보여 준다.
    private static final Sort INSERTED_ORDER = Sort.by("id");

    private final SkillRepository skillRepository;
    private final RegionRepository regionRepository;
    private final TalentTagRepository talentTagRepository;

    /** 이름에 검색어가 들어간 스킬을 이름 순으로 준다. 대소문자는 가리지 않는다. 검색어가 없거나 빈칸뿐이면 전부 준다. */
    public List<SkillResponse> findSkills(String query) {
        String keyword = query == null ? "" : query.strip();
        return skillRepository.findByNameContainingOrderByName(keyword).stream()
                .map(SkillResponse::from)
                .toList();
    }

    public List<ReferenceResponse> findRegions() {
        return regionRepository.findAll(INSERTED_ORDER).stream()
                .map(ReferenceResponse::from)
                .toList();
    }

    public List<ReferenceResponse> findTalentTags() {
        return talentTagRepository.findAll(INSERTED_ORDER).stream()
                .map(ReferenceResponse::from)
                .toList();
    }
}
