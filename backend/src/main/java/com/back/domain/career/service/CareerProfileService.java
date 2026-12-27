package com.back.domain.career.service;

import com.back.domain.career.dto.CareerProfileResponse;
import com.back.domain.career.dto.CareerProfileSaveRequest;
import com.back.domain.career.dto.CareerProfileSaveRequest.SkillScore;
import com.back.domain.career.entity.CareerProfile;
import com.back.domain.career.entity.CareerProfileSkill;
import com.back.domain.career.repository.CareerProfileRepository;
import com.back.domain.recommendation.event.RecommendationStale;
import com.back.domain.reference.entity.Region;
import com.back.domain.reference.entity.Skill;
import com.back.domain.reference.repository.RegionRepository;
import com.back.domain.reference.repository.SkillRepository;
import com.back.domain.user.entity.User;
import com.back.domain.user.repository.UserRepository;
import com.back.global.exception.BusinessException;
import com.back.global.exception.ErrorCode;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/** 커리어 프로필 보기와 저장 (명세 0-D, 0-E). */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class CareerProfileService {

    private final CareerProfileRepository careerProfileRepository;
    private final UserRepository userRepository;
    private final SkillRepository skillRepository;
    private final RegionRepository regionRepository;
    private final Clock clock;
    private final ApplicationEventPublisher eventPublisher;

    /** 아직 없으면 빈 모양을 준다. */
    public CareerProfileResponse get(long userId) {
        return careerProfileRepository
                .findById(userId)
                .map(CareerProfileResponse::from)
                .orElseGet(CareerProfileResponse::empty);
    }

    /** 관심 직무, 연차, 스킬이 모두 있는지. */
    public boolean isFilled(long userId) {
        return careerProfileRepository.isFilled(userId);
    }

    /**
     * 프로필 전체를 바꾼다. 없으면 만든다.
     *
     * <p>회원 행을 먼저 잠가서 같은 회원의 저장을 한 줄로 세운다.
     *
     * <p>READ_COMMITTED 인 까닭: MySQL 의 기본값(REPEATABLE READ)은 스킬 줄을 지울 때 옆 회원 줄과의 빈틈까지 잠근다. 그러면 서로 다른
     * 회원이 동시에 저장할 때 교착 상태가 된다. 다른 트랜잭션 안에서 부르면 바깥 설정을 따르므로 바깥에도 같은 설정이 필요하다.
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public CareerProfileResponse save(long userId, CareerProfileSaveRequest request) {
        User user = userRepository
                .findWithLockById(userId)
                .orElseThrow(() -> new BusinessException(ErrorCode.LOGIN_REQUIRED));
        if (!user.isPhoneVerified()) {
            throw new BusinessException(ErrorCode.PHONE_NOT_VERIFIED);
        }
        List<CareerProfileSkill> skills = findSkills(request.skills());
        List<Region> regions = findRegions(request.regionIds());

        CareerProfile profile = careerProfileRepository.findById(userId).orElseGet(() -> new CareerProfile(userId));
        profile.replace(
                toInteger(request.careerYears()),
                request.education(),
                request.jobCategories(),
                request.companySizes(),
                regions,
                skills,
                // DB 는 마이크로초까지만 담는다. 미리 잘라야 응답과 저장된 값이 같다.
                LocalDateTime.now(clock).truncatedTo(ChronoUnit.MICROS));
        eventPublisher.publishEvent(new RecommendationStale.User(userId));
        return CareerProfileResponse.from(careerProfileRepository.save(profile));
    }

    /** 스킬을 찾고 점수를 검사한다. 문서 검토 결과도 같은 규칙을 쓴다. */
    public List<CareerProfileSkill> findSkills(List<SkillScore> items) {
        Set<Long> ids = new HashSet<>();
        for (SkillScore item : items) {
            if (!ids.add(item.id())) {
                throw new BusinessException(
                        ErrorCode.INVALID_INPUT, "같은 스킬을 두 번 넣을 수 없어요.", Map.of("skillId", item.id()));
            }
        }
        Map<Long, Skill> skills =
                skillRepository.findAllById(ids).stream().collect(Collectors.toMap(Skill::getId, Function.identity()));
        requireAllFound(ids, skills.keySet(), ErrorCode.UNKNOWN_SKILL, "skillIds");
        return items.stream()
                .map(item -> {
                    Skill skill = skills.get(item.id());
                    Integer score = toInteger(item.score());
                    checkScore(skill, score);
                    return new CareerProfileSkill(skill, score);
                })
                .toList();
    }

    /** 소수는 요청 검사가 이미 막았다. */
    private static Integer toInteger(BigDecimal value) {
        return value == null ? null : value.intValueExact();
    }

    /** 만점은 스킬마다 달라서 DB 제약이나 요청 검사로는 막을 수 없다. 음수는 요청 검사가 막는다. */
    private void checkScore(Skill skill, Integer score) {
        if (score == null) {
            return;
        }
        Integer maxScore = skill.getMaxScore();
        if (maxScore == null) {
            throw new BusinessException(
                    ErrorCode.INVALID_INPUT, "점수를 넣을 수 없는 스킬이에요: " + skill.getName(), Map.of("skillId", skill.getId()));
        }
        if (score > maxScore) {
            throw new BusinessException(
                    ErrorCode.INVALID_INPUT,
                    "%s 점수는 0점부터 %d점까지 넣을 수 있어요.".formatted(skill.getName(), maxScore),
                    Map.of("skillId", skill.getId(), "maxScore", maxScore));
        }
    }

    /** 지역을 찾는다. 문서 검토 결과도 같은 규칙을 쓴다. */
    public List<Region> findRegions(List<Long> regionIds) {
        Set<Long> ids = new HashSet<>(regionIds);
        List<Region> regions = regionRepository.findAllById(ids);
        Set<Long> foundIds = regions.stream().map(Region::getId).collect(Collectors.toSet());
        requireAllFound(ids, foundIds, ErrorCode.UNKNOWN_REGION, "regionIds");
        return regions;
    }

    private void requireAllFound(Set<Long> ids, Set<Long> foundIds, ErrorCode errorCode, String detailName) {
        List<Long> unknown =
                ids.stream().filter(id -> !foundIds.contains(id)).sorted().toList();
        if (!unknown.isEmpty()) {
            throw new BusinessException(errorCode, Map.of(detailName, unknown));
        }
    }
}
