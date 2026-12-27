package com.back.domain.auth.service;

import com.back.domain.auth.dto.PasswordResetConfirmRequest;
import com.back.domain.auth.mail.EmailSender;
import com.back.domain.auth.repository.PasswordResetTokenRepository;
import com.back.domain.auth.repository.RefreshTokenRepository;
import com.back.domain.user.entity.User;
import com.back.domain.user.repository.UserRepository;
import com.back.global.exception.BusinessException;
import com.back.global.exception.ErrorCode;
import java.net.URI;
import java.net.URISyntaxException;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.Base64;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.util.UriComponentsBuilder;

/**
 * 비밀번호 재설정 메일 보내기와 새 비밀번호 정하기 (명세 1-8, 1-9).
 *
 * <p>메일의 링크는 {@code {프론트 주소}/password-reset?token=...} 이다. 프론트 주소는 {@code app.frontend-url} 이고, 없으면 내 컴퓨터의
 * 프론트({@code http://localhost:3000})다. 배포 환경은 환경변수 {@code FRONTEND_URL} 로 반드시 넣어야 하고, 빠뜨리면 앱이 켜지지 않는다.
 */
@Slf4j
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
    private final MailSendLimiter mailSendLimiter;
    private final PasswordEncoder passwordEncoder;
    private final String frontendUrl;
    private final SecureRandom secureRandom = new SecureRandom();

    public PasswordResetService(
            UserRepository userRepository,
            PasswordResetTokenRepository passwordResetTokenRepository,
            RefreshTokenRepository refreshTokenRepository,
            EmailSender emailSender,
            MailSendLimiter mailSendLimiter,
            PasswordEncoder passwordEncoder,
            @Value("${app.frontend-url:http://localhost:3000}") String frontendUrl) {
        if (!isHttpUrl(frontendUrl)) {
            throw new IllegalArgumentException("app.frontend-url 은 https://example.com 처럼 호스트가 있는 http(s) 주소여야 합니다.");
        }
        this.userRepository = userRepository;
        this.passwordResetTokenRepository = passwordResetTokenRepository;
        this.refreshTokenRepository = refreshTokenRepository;
        this.emailSender = emailSender;
        this.mailSendLimiter = mailSendLimiter;
        this.passwordEncoder = passwordEncoder;
        this.frontendUrl = frontendUrl;
    }

    /**
     * 재설정 링크를 메일로 보낸다. 다시 부르면 새 링크를 보내고 이전 링크는 쓸 수 없게 된다. 새 메일을 보내지 못하면 이전 링크를 그대로 쓸 수 있다.
     *
     * <p>링크는 요청에 적힌 주소가 아니라 가입할 때 저장한 주소로 보낸다. DB 는 {@code victím@} 과 {@code victim@} 을 같은 값으로 보지만 둘은 다른
     * 메일함이라, 적힌 주소로 보내면 남의 링크를 받을 수 있다. 다시 보내기 대기도 같은 까닭으로 이메일이 아니라 계정에 건다.
     *
     * @throws BusinessException 가입하지 않은 이메일이면 {@link ErrorCode#EMAIL_NOT_FOUND}, 소셜 계정이면 {@link
     *     ErrorCode#SOCIAL_ACCOUNT_NO_PASSWORD}, 1분 안에 다시 부르면 {@link ErrorCode#TOO_MANY_REQUESTS}, IP 나 서버 전체의 상한이면
     *     {@link ErrorCode#MAIL_LIMIT_EXCEEDED}
     */
    public void sendResetLink(String rawEmail, String clientIp) {
        String email = AuthService.normalizeEmail(rawEmail);
        User user =
                userRepository.findByEmail(email).orElseThrow(() -> new BusinessException(ErrorCode.EMAIL_NOT_FOUND));
        if (!user.hasPassword()) {
            throw new BusinessException(ErrorCode.SOCIAL_ACCOUNT_NO_PASSWORD);
        }
        long userId = user.getId();
        if (!passwordResetTokenRepository.tryStartCooldown(userId, RESEND_COOLDOWN)) {
            throw new BusinessException(ErrorCode.TOO_MANY_REQUESTS);
        }
        String token = newToken();
        try {
            mailSendLimiter.sendPasswordReset(
                    clientIp,
                    () -> passwordResetTokenRepository.save(token, userId, TOKEN_TTL),
                    () -> emailSender.sendPasswordResetLink(user.getEmail(), resetLink(token), TOKEN_TTL));
        } catch (RuntimeException e) {
            // 메일을 못 보냈으면 새 토큰을 버리고, 대기 표시를 지워 바로 다시 받을 수 있게 한다 (가입 코드와 같다).
            passwordResetTokenRepository.clearCooldown(userId);
            passwordResetTokenRepository.delete(token);
            throw e;
        }
        passwordResetTokenRepository.replacePrevious(token, userId, TOKEN_TTL);
    }

    /**
     * 새 비밀번호로 바꾸고, 그 사용자의 Refresh 토큰을 모두 지워 모든 기기에서 로그아웃시킨다.
     *
     * <p>Refresh 토큰은 커밋한 뒤에 지운다. 먼저 지우면 커밋 전까지 옛 비밀번호로 로그인한 기기의 토큰이 남는다. 커밋과 겹친 로그인과 토큰 다시 받기는
     * {@link AuthService} 가 막는다.
     *
     * <p>Redis 가 끊겨 지우지 못해도 비밀번호는 이미 바뀌었으므로 성공으로 답한다. 남은 토큰은 비밀번호 표식이 달라 {@link AuthService#refresh} 가
     * 받지 않는다.
     *
     * <p>재설정 토큰은 꺼내면서 지워 한 번만 쓸 수 있다. 확인이 다를 때는 토큰을 쓰지 않으므로 같은 링크로 다시 해 볼 수 있다.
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
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                try {
                    refreshTokenRepository.deleteAllByUserId(userId);
                } catch (RuntimeException e) {
                    log.warn("비밀번호를 재설정한 뒤 Refresh 토큰을 지우지 못했습니다. userId={}", userId, e);
                }
            }
        });
    }

    private static boolean isHttpUrl(String url) {
        try {
            URI uri = new URI(url);
            return ("http".equalsIgnoreCase(uri.getScheme()) || "https".equalsIgnoreCase(uri.getScheme()))
                    && uri.getHost() != null;
        } catch (URISyntaxException e) {
            return false;
        }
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
