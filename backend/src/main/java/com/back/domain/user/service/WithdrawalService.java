package com.back.domain.user.service;

import com.back.domain.auth.repository.PasswordResetTokenRepository;
import com.back.domain.auth.repository.RefreshTokenRepository;
import com.back.domain.user.repository.PhoneCodeRepository;
import com.back.domain.user.repository.WithdrawalRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/** 회원 탈퇴 (명세 1-13). */
@Slf4j
@Service
@RequiredArgsConstructor
public class WithdrawalService {

    private final WithdrawalRepository withdrawalRepository;
    private final RefreshTokenRepository refreshTokenRepository;
    private final PasswordResetTokenRepository passwordResetTokenRepository;
    private final PhoneCodeRepository phoneCodeRepository;
    private final TransactionTemplate transactionTemplate;

    /**
     * 계정과 딸린 데이터를 모두 지우고 모든 기기에서 로그아웃시킨다. 되돌릴 수 없다. 이미 탈퇴했으면 아무것도 하지 않는다.
     *
     * <p>Redis 는 커밋한 뒤에 지운다. 먼저 지우면 DB 가 롤백됐을 때 탈퇴는 안 됐는데 로그아웃만 된다. 그래서 이 메서드에는 {@code @Transactional}
     * 을 붙이지 않는다.
     */
    public void withdraw(long userId) {
        transactionTemplate.executeWithoutResult(status -> {
            if (withdrawalRepository.lockUser(userId)) {
                withdrawalRepository.deleteAll(userId);
            }
        });
        try {
            refreshTokenRepository.deleteAllByUserId(userId);
            passwordResetTokenRepository.deleteByUserId(userId);
            phoneCodeRepository.deleteByUserId(userId);
        } catch (DataAccessException e) {
            // 탈퇴는 이미 끝났으니 실패로 알리지 않는다. 남은 토큰은 회원이 없어 쓸 수 없고, 유효 시간이 지나면 사라진다.
            log.warn("탈퇴한 회원의 토큰과 인증 코드를 지우지 못했습니다. userId={}", userId, e);
        }
    }
}
