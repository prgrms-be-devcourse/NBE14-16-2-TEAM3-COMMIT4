package com.back.domain.auth.service;

import com.back.domain.auth.dto.SignupRequest;
import com.back.domain.auth.dto.SignupRequest.Agreements;
import com.back.domain.auth.mail.EmailSender;
import com.back.domain.auth.repository.EmailCodeRepository;
import com.back.domain.auth.service.AuthService.IssuedTokens;
import com.back.domain.auth.service.AuthService.LoginResult;
import com.back.domain.user.entity.User;
import com.back.domain.user.repository.UserRepository;
import com.back.global.exception.BusinessException;
import com.back.global.exception.ErrorCode;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneId;
import lombok.RequiredArgsConstructor;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 가입 이메일 코드 보내기와 회원가입 (명세 1-1, 1-2).
 *
 * <p>가입하면 약관 동의 기록, 알림 설정, 알림 시점을 함께 만들고 바로 로그인시킨다.
 */
@Service
@RequiredArgsConstructor
public class SignupService {

    /** 코드 유효 시간. 명세 1-1 (제안). */
    static final Duration CODE_TTL = Duration.ofMinutes(10);

    /** 같은 이메일로 다시 보낼 수 있을 때까지. 명세 0-4 의 429 (제안: 1분 1회). */
    static final Duration RESEND_COOLDOWN = Duration.ofMinutes(1);

    /** 이만큼 틀리면 코드를 무효로 한다. 명세 1-2 (제안: 5번). */
    static final int MAX_ATTEMPTS = 5;

    private static final int CODE_BOUND = 1_000_000;

    /** DB 의 시각은 한국 시간으로 저장한다 (명세 정할 것 17). */
    private static final ZoneId KOREA = ZoneId.of("Asia/Seoul");

    private final UserRepository userRepository;
    private final UserRegistrar userRegistrar;
    private final EmailCodeRepository emailCodeRepository;
    private final EmailSender emailSender;
    private final MailSendLimiter mailSendLimiter;
    private final PasswordEncoder passwordEncoder;
    private final AuthService authService;
    private final SecureRandom secureRandom = new SecureRandom();

    /**
     * 6자리 코드를 만들어 메일로 보낸다. 다시 부르면 새 코드를 보내고 이전 코드는 무효가 된다.
     *
     * @throws BusinessException 이미 가입한 이메일이면 {@link ErrorCode#EMAIL_ALREADY_EXISTS}, 1분 안에 다시 부르면 {@link
     *     ErrorCode#TOO_MANY_REQUESTS}, IP 나 서버 전체의 상한이면 {@link ErrorCode#MAIL_LIMIT_EXCEEDED}
     */
    public void sendEmailCode(String rawEmail, String clientIp) {
        String email = AuthService.normalizeEmail(rawEmail);
        if (userRepository.existsByEmail(email)) {
            throw new BusinessException(ErrorCode.EMAIL_ALREADY_EXISTS);
        }
        if (!emailCodeRepository.tryStartCooldown(email, RESEND_COOLDOWN)) {
            throw new BusinessException(ErrorCode.TOO_MANY_REQUESTS);
        }
        String code = String.format("%06d", secureRandom.nextInt(CODE_BOUND));
        try {
            // 상한이면 코드를 저장하지 않아, 전에 받은 코드를 그대로 쓸 수 있다.
            mailSendLimiter.sendSignup(
                    clientIp,
                    () -> emailCodeRepository.save(email, code, CODE_TTL),
                    () -> emailSender.sendSignupCode(email, code, CODE_TTL));
        } catch (RuntimeException e) {
            // 메일을 못 보냈으면 대기 표시를 지워 바로 다시 받을 수 있게 한다. 저장한 코드는 받은 사람이 없으니 그대로 둬도 된다.
            emailCodeRepository.clearCooldown(email);
            throw e;
        }
    }

    /**
     * 가입하고 바로 로그인시킨다.
     *
     * @throws BusinessException 비밀번호 확인이 다르면 {@link ErrorCode#PASSWORD_MISMATCH}, 필수 약관에 동의하지 않았으면 {@link
     *     ErrorCode#REQUIRED_TERMS_NOT_AGREED}, 이미 가입했으면 {@link ErrorCode#EMAIL_ALREADY_EXISTS}, 코드가 틀리면 {@link
     *     ErrorCode#INVALID_VERIFICATION_CODE}, 코드가 없거나 너무 많이 틀렸으면 {@link ErrorCode#VERIFICATION_CODE_EXPIRED}
     */
    @Transactional
    public LoginResult signup(SignupRequest request) {
        if (!request.password().equals(request.passwordConfirm())) {
            throw new BusinessException(ErrorCode.PASSWORD_MISMATCH);
        }
        Agreements agreements = request.agreements();
        UserRegistrar.requireTerms(agreements);
        String email = AuthService.normalizeEmail(request.email());
        if (userRepository.existsByEmail(email)) {
            throw new BusinessException(ErrorCode.EMAIL_ALREADY_EXISTS);
        }
        verifyEmailCode(email, request.emailCode());

        LocalDateTime now = LocalDateTime.now(KOREA);
        User newUser = User.withPassword(email, request.nickname(), passwordEncoder.encode(request.password()));
        newUser.verifyEmail(now);
        User user = userRegistrar.register(newUser, agreements, now);

        // 저장이 모두 끝난 뒤에 코드를 지운다. 저장에 실패하면 같은 코드로 다시 가입할 수 있다.
        discardEmailCode(email);
        IssuedTokens tokens = authService.issueTokens(user);
        return new LoginResult(tokens, user);
    }

    /**
     * 코드가 맞는지 본다. 틀리면 횟수를 올리고, 너무 많이 틀리면 코드를 무효로 한다. 맞힌 코드는 가입이 끝난 뒤 {@link #discardEmailCode}로 지운다.
     *
     * <p>소셜 가입 (명세 1-7) 에서도 제공자가 인증해 주지 않은 이메일을 확인할 때 쓴다.
     */
    public void verifyEmailCode(String email, String code) {
        switch (emailCodeRepository.verify(email, code.strip(), MAX_ATTEMPTS)) {
            case MATCH -> {}
            case MISMATCH -> throw new BusinessException(ErrorCode.INVALID_VERIFICATION_CODE);
            case EXPIRED -> throw new BusinessException(ErrorCode.VERIFICATION_CODE_EXPIRED);
        }
    }

    /** 다 쓴 코드를 지운다. */
    public void discardEmailCode(String email) {
        emailCodeRepository.delete(email);
    }
}
