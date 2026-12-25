package com.back.domain.user.service;

import com.back.domain.user.entity.User;
import com.back.domain.user.repository.UserRepository;
import com.back.global.exception.BusinessException;
import com.back.global.exception.ErrorCode;
import java.time.Clock;
import java.time.LocalDateTime;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 외부 AI 처리 동의 (명세 4-4). */
@Service
@RequiredArgsConstructor
public class AiConsentService {

    private final UserRepository userRepository;
    private final Clock clock;

    /** 이미 동의했으면 처음 시각을 그대로 둔다. 회원 행을 잠그고 읽어서 동시에 두 번 불러도 같다. */
    @Transactional
    public void consent(long userId) {
        User user = userRepository
                .findWithLockById(userId)
                .orElseThrow(() -> new BusinessException(ErrorCode.INVALID_TOKEN)); // 탈퇴한 회원의 토큰
        user.consentToAi(LocalDateTime.now(clock));
    }
}
