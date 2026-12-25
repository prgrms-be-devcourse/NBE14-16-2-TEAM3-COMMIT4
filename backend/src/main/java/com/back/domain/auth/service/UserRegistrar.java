package com.back.domain.auth.service;

import com.back.domain.auth.dto.SignupRequest.Agreements;
import com.back.domain.notification.entity.NotificationSetting;
import com.back.domain.notification.entity.NotificationTiming;
import com.back.domain.notification.repository.NotificationSettingRepository;
import com.back.domain.notification.repository.NotificationTimingRepository;
import com.back.domain.user.entity.TermsAgreement;
import com.back.domain.user.entity.TermsType;
import com.back.domain.user.entity.User;
import com.back.domain.user.repository.TermsAgreementRepository;
import com.back.domain.user.repository.UserRepository;
import com.back.global.exception.BusinessException;
import com.back.global.exception.ErrorCode;
import java.time.LocalDateTime;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** 새 회원과, 가입할 때 함께 만드는 약관 동의 기록·알림 설정을 저장한다. 이메일 가입과 소셜 가입이 같이 쓴다. */
@Component
@RequiredArgsConstructor
class UserRegistrar {

    private final UserRepository userRepository;
    private final TermsAgreementRepository termsAgreementRepository;
    private final NotificationSettingRepository notificationSettingRepository;
    private final NotificationTimingRepository notificationTimingRepository;

    static void requireTerms(Agreements agreements) {
        if (!agreements.service() || !agreements.privacy()) {
            throw new BusinessException(ErrorCode.REQUIRED_TERMS_NOT_AGREED);
        }
    }

    /**
     * 회원과 딸린 기록을 저장한다. 부르는 쪽의 트랜잭션 안에서만 쓴다.
     *
     * @throws BusinessException 같은 이메일로 거의 동시에 가입했으면 {@link ErrorCode#EMAIL_ALREADY_EXISTS}
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public User register(User newUser, Agreements agreements, LocalDateTime now) {
        User user;
        try {
            user = userRepository.saveAndFlush(newUser);
        } catch (DataIntegrityViolationException e) {
            // 같은 이메일로 거의 동시에 두 번 가입한 경우. 앞의 existsByEmail 을 지나쳐 UNIQUE 에 걸린다.
            // 다른 제약(닉네임 등)에 걸린 것까지 이메일 중복으로 알리지 않도록 이메일 UNIQUE 일 때만 바꾼다.
            if (violates(e, "uk_users_email")) {
                throw new BusinessException(ErrorCode.EMAIL_ALREADY_EXISTS);
            }
            throw e;
        }
        long userId = user.getId();
        termsAgreementRepository.saveAll(List.of(
                new TermsAgreement(userId, TermsType.SERVICE, true, now),
                new TermsAgreement(userId, TermsType.PRIVACY, true, now),
                new TermsAgreement(userId, TermsType.RECOMMEND_NOTI, agreements.recommendNotification(), now)));
        notificationSettingRepository.save(NotificationSetting.initial(userId, agreements.recommendNotification()));
        notificationTimingRepository.saveAll(NotificationTiming.initial(userId));
        notificationTimingRepository.flush();
        return user;
    }

    static boolean violates(DataIntegrityViolationException e, String constraint) {
        String message = e.getMostSpecificCause().getMessage();
        return message != null && message.contains(constraint);
    }
}
