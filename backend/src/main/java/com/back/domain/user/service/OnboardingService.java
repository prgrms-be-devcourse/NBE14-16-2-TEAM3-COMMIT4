package com.back.domain.user.service;

import com.back.domain.career.service.CareerProfileService;
import com.back.domain.document.entity.DocType;
import com.back.domain.document.repository.BaseDocumentRepository;
import com.back.domain.user.dto.OnboardingResponse;
import com.back.domain.user.entity.User;
import com.back.domain.user.repository.UserRepository;
import com.back.global.exception.BusinessException;
import com.back.global.exception.ErrorCode;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 시작하기 진행 상태 (명세 0-C). */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class OnboardingService {

    private final UserRepository userRepository;
    private final CareerProfileService careerProfileService;
    private final BaseDocumentRepository baseDocumentRepository;

    /** @throws BusinessException 탈퇴한 회원의 토큰이면 {@link ErrorCode#INVALID_TOKEN} */
    public OnboardingResponse get(long userId) {
        User user = userRepository.findById(userId).orElseThrow(() -> new BusinessException(ErrorCode.INVALID_TOKEN));
        return new OnboardingResponse(
                user.isPhoneVerified(),
                careerProfileService.isFilled(userId),
                baseDocumentRepository.findVersionId(userId, DocType.RESUME).isPresent());
    }
}
