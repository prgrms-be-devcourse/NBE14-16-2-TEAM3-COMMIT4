package com.back.domain.user.service;

import com.back.domain.auth.repository.PasswordResetTokenRepository;
import com.back.domain.auth.repository.RefreshTokenRepository;
import com.back.domain.auth.service.AuthService;
import com.back.domain.auth.service.AuthService.IssuedTokens;
import com.back.domain.career.service.CareerProfileService;
import com.back.domain.user.dto.MyAccountResponse;
import com.back.domain.user.dto.MyAccountUpdateRequest;
import com.back.domain.user.dto.PasswordChangeRequest;
import com.back.domain.user.entity.User;
import com.back.domain.user.repository.UserRepository;
import com.back.global.exception.BusinessException;
import com.back.global.exception.ErrorCode;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataAccessException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/** 내 계정 보기, 닉네임과 화면 설정 바꾸기, 비밀번호 바꾸기 (명세 1-10, 1-11, 1-12). */
@Slf4j
@Service
@RequiredArgsConstructor
public class MyAccountService {

    private final UserRepository userRepository;
    private final RefreshTokenRepository refreshTokenRepository;
    private final PasswordResetTokenRepository passwordResetTokenRepository;
    private final AuthService authService;
    private final CareerProfileService careerProfileService;
    private final PasswordEncoder passwordEncoder;
    private final TransactionTemplate transactionTemplate;

    @Transactional(readOnly = true)
    public MyAccountResponse get(long userId) {
        return toResponse(found(userRepository.findById(userId)));
    }

    /** 보낸 칸만 바꾼다. */
    @Transactional
    public MyAccountResponse update(long userId, MyAccountUpdateRequest request) {
        User user = found(userRepository.findById(userId));
        if (request.nickname() != null) {
            user.changeNickname(request.nickname());
        }
        if (request.theme() != null) {
            user.changeTheme(request.theme());
        }
        return toResponse(user);
    }

    /**
     * 비밀번호를 바꾸고 다른 기기를 모두 로그아웃시킨다. 지금 기기는 돌려준 새 Refresh 토큰으로 로그인을 이어 간다. 받아 두고 쓰지 않은 재설정 링크도 쓸 수
     * 없게 한다. 남겨 두면 메일함을 본 사람이 방금 바꾼 비밀번호를 다시 바꿀 수 있다.
     *
     * <p>지금 기기의 Refresh 토큰만 빼고 지울 수는 없다. 쿠키의 경로가 {@code /api/v1/auth} 라 이 요청에는 붙어 오지 않기 때문이다. 토큰은 재설정(1-9)과
     * 같은 까닭으로 커밋한 뒤에 지운다. 그래서 이 메서드에는 {@code @Transactional} 을 붙이지 않는다.
     *
     * <p>Redis 가 끊겨도 비밀번호는 이미 바뀌었으므로 성공으로 끝낸다. 지우지 못한 Refresh 토큰은 비밀번호 표식이 달라 {@link AuthService#refresh} 가
     * 받지 않는다. 지우지 못한 재설정 링크는 유효 시간이 지날 때까지 남는다.
     *
     * @return 지금 기기의 새 토큰. 그 사이 비밀번호가 또 바뀌었거나 토큰을 저장하지 못했으면 빈 값(다시 로그인해야 한다)
     * @throws BusinessException 소셜 계정이면 {@link ErrorCode#SOCIAL_ACCOUNT_NO_PASSWORD}, 새 비밀번호와 확인이 다르면 {@link
     *     ErrorCode#PASSWORD_MISMATCH}, 현재 비밀번호가 틀리면 {@link ErrorCode#WRONG_CURRENT_PASSWORD}
     */
    public Optional<IssuedTokens> changePassword(long userId, PasswordChangeRequest request) {
        User changed = transactionTemplate.execute(status -> {
            // 줄을 잠그고 읽는다. 그러지 않으면 동시에 끝난 재설정을, 옛 비밀번호로 보낸 이 요청이 덮어쓸 수 있다.
            User user = found(userRepository.findWithLockById(userId));
            if (!user.hasPassword()) {
                throw new BusinessException(ErrorCode.SOCIAL_ACCOUNT_NO_PASSWORD);
            }
            if (!request.newPassword().equals(request.newPasswordConfirm())) {
                throw new BusinessException(ErrorCode.PASSWORD_MISMATCH);
            }
            if (!passwordEncoder.matches(request.currentPassword(), user.getPasswordHash())) {
                throw new BusinessException(ErrorCode.WRONG_CURRENT_PASSWORD);
            }
            user.changePassword(passwordEncoder.encode(request.newPassword()));
            return user;
        });
        deleteOrLog("재설정 링크", userId, () -> passwordResetTokenRepository.deleteByUserId(userId));
        deleteOrLog("Refresh 토큰", userId, () -> refreshTokenRepository.deleteAllByUserId(userId));
        try {
            return authService.issueTokensIfPasswordUnchanged(changed);
        } catch (DataAccessException e) {
            log.warn("비밀번호를 바꾼 뒤 새 토큰을 만들지 못했습니다. userId={}", userId, e);
            return Optional.empty();
        }
    }

    private static void deleteOrLog(String target, long userId, Runnable delete) {
        try {
            delete.run();
        } catch (DataAccessException e) {
            log.warn("비밀번호를 바꾼 뒤 {} 지우기에 실패했습니다. userId={}", target, userId, e);
        }
    }

    private MyAccountResponse toResponse(User user) {
        // 소셜 로그인(CM4-28)이 social_accounts 를 채운다. 이메일로 가입한 회원은 볼 필요가 없다.
        String socialProvider = user.hasPassword()
                ? null
                : userRepository.findSocialProvider(user.getId()).orElse(null);
        return MyAccountResponse.of(user, socialProvider, careerProfileService.isFilled(user.getId()));
    }

    /** 토큰은 아직 쓸 수 있는데 회원이 없으면(탈퇴) 다시 로그인하게 한다. */
    private static User found(Optional<User> user) {
        return user.orElseThrow(() -> new BusinessException(ErrorCode.INVALID_TOKEN));
    }
}
