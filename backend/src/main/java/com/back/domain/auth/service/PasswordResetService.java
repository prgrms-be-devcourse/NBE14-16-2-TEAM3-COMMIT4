package com.back.domain.auth.service;

import com.back.domain.auth.dto.PasswordResetConfirmRequest;
import com.back.domain.auth.mail.EmailSender;
import com.back.domain.auth.repository.PasswordResetTokenRepository;
import com.back.domain.auth.repository.RefreshTokenRepository;
import com.back.domain.user.entity.User;
import com.back.domain.user.repository.UserRepository;
import com.back.global.exception.BusinessException;
import com.back.global.exception.ErrorCode;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.Base64;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.util.UriComponentsBuilder;

/**
 * 비밀번호 재설정 메일 보내기와 새 비밀번호 정하기 (명세 1-8, 1-9).
 *
 * <p>메일의 링크는 {@code {프론트 주소}/password-reset?token=...} 이다. 프론트 주소는 {@code app.frontend-url} 로 바꿀 수 있고, 없으면
 * 내 컴퓨터의 프론트({@code http://localhost:3000})다.
 */
@Service
public class PasswordResetService {

    /** 링크를 쓸 수 있는 시간. 명세 1-8 (제안: 30분). */
    static final Duration TOKEN_TTL = Duration.ofMinutes(30);

    /** 같은 이메일로 다시 보낼 수 있을 때까지. 가입 코드(1-1)와 같은 1분. */
    static final Duration RESEND_COOLDOWN = Duration.ofMinutes(1);

    private static final int TOKEN_BYTES = 32;

    /** 토큰은 32바이트를 Base64URL 로 바꾼 43자다. 이보다 훨씬 긴 값은 해시하지 않고 바로 거른다. */
    private static final int TOKEN_MAX_LENGTH = 100;

    private final UserRepository userRepository;
    private final PasswordResetTokenRepository passwordResetTokenRepository;
    private final RefreshTokenRepository refreshTokenRepository;
    private final EmailSender emailSender;
    private final PasswordEncoder passwordEncoder;
    private final String frontendUrl;
    private final SecureRandom secureRandom = new SecureRandom();

    public PasswordResetService(
            UserRepository userRepository,
            PasswordResetTokenRepository passwordResetTokenRepository,
            RefreshTokenRepository refreshTokenRepository,
            EmailSender emailSender,
            PasswordEncoder passwordEncoder,
            @Value("${app.frontend-url:http://localhost:3000}") String frontendUrl) {
        this.userRepository = userRepository;
        this.passwordResetTokenRepository = passwordResetTokenRepository;
        this.refreshTokenRepository = refreshTokenRepository;
        this.emailSender = emailSender;
        this.passwordEncoder = passwordEncoder;
        this.frontendUrl = frontendUrl;
    }

    /**
     * 재설정 링크를 메일로 보낸다. 다시 부르면 새 링크를 보내고 이전 링크는 쓸 수 없게 된다.
     *
     * @throws BusinessException 가입하지 않은 이메일이면 {@link ErrorCode#EMAIL_NOT_FOUND}, 소셜 계정이면 {@link
     *     ErrorCode#SOCIAL_ACCOUNT_NO_PASSWORD}, 1분 안에 다시 부르면 {@link ErrorCode#TOO_MANY_REQUESTS}
     */
    public void sendResetLink(String rawEmail) {
        String email = AuthService.normalizeEmail(rawEmail);
        User user =
                userRepository.findByEmail(email).orElseThrow(() -> new BusinessException(ErrorCode.EMAIL_NOT_FOUND));
        if (!user.hasPassword()) {
            throw new BusinessException(ErrorCode.SOCIAL_ACCOUNT_NO_PASSWORD);
        }
        if (!passwordResetTokenRepository.tryStartCooldown(email, RESEND_COOLDOWN)) {
            throw new BusinessException(ErrorCode.TOO_MANY_REQUESTS);
        }
        String token = newToken();
        try {
            passwordResetTokenRepository.save(token, user.getId(), TOKEN_TTL);
            emailSender.sendPasswordResetLink(email, resetLink(token));
        } catch (RuntimeException e) {
            // 메일을 못 보냈으면 대기 표시를 지워 바로 다시 받을 수 있게 한다 (가입 코드와 같다).
            passwordResetTokenRepository.clearCooldown(email);
            throw e;
        }
    }

    /**
     * 새 비밀번호로 바꾸고, 그 사용자의 Refresh 토큰을 모두 지워 모든 기기에서 로그아웃시킨다.
     *
     * <p>토큰은 꺼내면서 지워 한 번만 쓸 수 있다. 확인이 다를 때는 토큰을 쓰지 않으므로 같은 링크로 다시 해 볼 수 있다.
     *
     * @throws BusinessException 새 비밀번호와 확인이 다르면 {@link ErrorCode#PASSWORD_MISMATCH}, 토큰이 틀리거나 만료됐거나 이미 썼으면
     *     {@link ErrorCode#INVALID_RESET_TOKEN}
     */
    @Transactional
    public void confirm(PasswordResetConfirmRequest request) {
        if (!request.newPassword().equals(request.newPasswordConfirm())) {
            throw new BusinessException(ErrorCode.PASSWORD_MISMATCH);
        }
        String token = request.token();
        if (token == null || token.isBlank() || token.length() > TOKEN_MAX_LENGTH) {
            throw new BusinessException(ErrorCode.INVALID_RESET_TOKEN);
        }
        long userId = passwordResetTokenRepository
                .consume(token.strip())
                .orElseThrow(() -> new BusinessException(ErrorCode.INVALID_RESET_TOKEN));
        // 링크를 받은 뒤 탈퇴했거나, 그 사이 소셜 계정으로 바뀐 경우.
        User user = userRepository
                .findById(userId)
                .filter(User::hasPassword)
                .orElseThrow(() -> new BusinessException(ErrorCode.INVALID_RESET_TOKEN));

        user.changePassword(passwordEncoder.encode(request.newPassword()));
        userRepository.flush();
        refreshTokenRepository.deleteAllByUserId(userId);
    }

    private String resetLink(String token) {
        return UriComponentsBuilder.fromUriString(frontendUrl)
                .path("/password-reset")
                .queryParam("token", token)
                .build()
                .toUriString();
    }

    private String newToken() {
        byte[] bytes = new byte[TOKEN_BYTES];
        secureRandom.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }
}
