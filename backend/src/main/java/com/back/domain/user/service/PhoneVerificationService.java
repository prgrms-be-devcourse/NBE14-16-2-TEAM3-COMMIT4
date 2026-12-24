package com.back.domain.user.service;

import com.back.domain.user.repository.PhoneCodeRepository;
import com.back.domain.user.repository.UserRepository;
import com.back.domain.user.sms.SmsSender;
import com.back.global.exception.BusinessException;
import com.back.global.exception.ErrorCode;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.regex.Pattern;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/** 휴대폰 코드 보내기와 인증 (명세 0-A, 0-B). 시작하기와 번호 바꾸기에서 같이 쓴다. */
@Service
@RequiredArgsConstructor
public class PhoneVerificationService {

    /** 코드 유효 시간. 명세 0-A. */
    static final Duration CODE_TTL = Duration.ofMinutes(3);

    /** 다시 보낼 수 있을 때까지. 명세 0-4 의 429 (제안: 1분 1회). */
    static final Duration RESEND_COOLDOWN = Duration.ofMinutes(1);

    /** 이만큼 틀리면 코드를 무효로 한다. 명세 0-B (제안: 5번). */
    static final int MAX_ATTEMPTS = 5;

    private static final int CODE_BOUND = 1_000_000;

    /** DB 의 시각은 한국 시간으로 저장한다 (명세 정할 것 17). */
    private static final ZoneId KOREA = ZoneId.of("Asia/Seoul");

    /** 010 과, 아직 남아 있는 옛 번호(011, 016~019). */
    private static final Pattern PHONE_NUMBER = Pattern.compile("010\\d{8}|01[16-9]\\d{7,8}");

    private final UserRepository userRepository;
    private final PhoneCodeRepository phoneCodeRepository;
    private final SmsSender smsSender;
    private final SecureRandom secureRandom = new SecureRandom();

    /**
     * 6자리 코드를 만들어 문자로 보낸다. 다시 부르면 새 코드를 보내고 이전 코드는 무효가 된다.
     *
     * @throws BusinessException 휴대폰 번호가 아니면 {@link ErrorCode#INVALID_PHONE_NUMBER}, 1분 안에 다시 부르면 {@link
     *     ErrorCode#TOO_MANY_REQUESTS}, 탈퇴한 회원이면 {@link ErrorCode#INVALID_TOKEN}
     */
    public void sendCode(long userId, String rawPhoneNumber) {
        String phoneNumber = normalize(rawPhoneNumber);
        if (!PHONE_NUMBER.matcher(phoneNumber).matches()) {
            throw new BusinessException(ErrorCode.INVALID_PHONE_NUMBER);
        }
        if (!userRepository.existsById(userId)) {
            throw new BusinessException(ErrorCode.INVALID_TOKEN);
        }
        if (!phoneCodeRepository.tryStartCooldown(userId, phoneNumber, RESEND_COOLDOWN)) {
            throw new BusinessException(ErrorCode.TOO_MANY_REQUESTS);
        }
        String code = String.format("%06d", secureRandom.nextInt(CODE_BOUND));
        try {
            phoneCodeRepository.save(userId, phoneNumber, code, CODE_TTL);
            smsSender.sendVerificationCode(phoneNumber, code);
        } catch (RuntimeException e) {
            // 문자를 못 보냈으면 대기 표시를 지워 바로 다시 받을 수 있게 한다.
            phoneCodeRepository.clearCooldown(userId, phoneNumber);
            throw e;
        }
    }

    /**
     * 코드가 맞으면 그 번호를 인증된 번호로 저장한다. 이미 인증한 번호가 있으면 새 번호로 바뀐다.
     *
     * @throws BusinessException 코드가 틀리면 {@link ErrorCode#INVALID_VERIFICATION_CODE}, 그 번호로 받은 코드가 없거나 너무 많이 틀렸으면
     *     {@link ErrorCode#VERIFICATION_CODE_EXPIRED}, 탈퇴한 회원이면 {@link ErrorCode#INVALID_TOKEN}
     */
    public void verify(long userId, String rawPhoneNumber, String code) {
        String phoneNumber = normalize(rawPhoneNumber);
        switch (phoneCodeRepository.consume(userId, phoneNumber, code.strip(), MAX_ATTEMPTS)) {
            case MATCH -> {}
            case MISMATCH -> throw new BusinessException(ErrorCode.INVALID_VERIFICATION_CODE);
            case EXPIRED -> throw new BusinessException(ErrorCode.VERIFICATION_CODE_EXPIRED);
        }
        int saved;
        try {
            saved = userRepository.saveVerifiedPhone(userId, phoneNumber, LocalDateTime.now(KOREA));
        } catch (RuntimeException e) {
            // 맞은 코드는 이미 지워졌다. 대기 표시를 지워 바로 새 코드를 받을 수 있게 한다.
            phoneCodeRepository.clearCooldown(userId, phoneNumber);
            throw e;
        }
        if (saved == 0) {
            throw new BusinessException(ErrorCode.INVALID_TOKEN);
        }
    }

    /** 하이픈과 공백을 뺀다. {@code 010-1234-5678} 로 보내도 받는다. */
    private static String normalize(String phoneNumber) {
        return phoneNumber.replaceAll("[\\s-]", "");
    }
}
