package com.back.domain.user.dto;

/**
 * 시작하기 진행 상태 (명세 0-C). 시작하기 창을 어느 단계부터 보여 줄지 정할 때 쓴다.
 *
 * @param careerProfileFilled 관심 직무, 연차, 스킬이 모두 채워졌는지
 * @param hasBaseResume 베이스 이력서를 정했는지
 */
public record OnboardingResponse(boolean phoneVerified, boolean careerProfileFilled, boolean hasBaseResume) {}
