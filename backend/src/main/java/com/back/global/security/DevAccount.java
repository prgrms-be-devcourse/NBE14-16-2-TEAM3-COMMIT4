package com.back.global.security;

import com.back.domain.notification.entity.NotificationSetting;
import com.back.domain.notification.entity.NotificationTiming;
import com.back.domain.notification.repository.NotificationSettingRepository;
import com.back.domain.notification.repository.NotificationTimingRepository;
import com.back.domain.user.entity.User;
import com.back.domain.user.repository.UserRepository;
import java.time.LocalDateTime;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * 내 컴퓨터(local 프로필)에서만 쓰는 개발용 테스트 계정. 앱이 켜질 때 없으면 만든다.
 *
 * <p>비밀번호가 없는 계정이다. 로그인 API 대신 {@code POST /api/v1/dev/token}으로 이 계정의 토큰을 받는다.
 */
@Slf4j
@Profile("local")
@Component
@RequiredArgsConstructor
public class DevAccount implements ApplicationRunner {

    public static final String EMAIL = "dev@seoryufit.local";
    public static final String NICKNAME = "개발용";

    private final UserRepository userRepository;
    private final NotificationSettingRepository notificationSettingRepository;
    private final NotificationTimingRepository notificationTimingRepository;

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        User user = userRepository.findByEmail(EMAIL).orElseGet(this::create);
        // 가입 API 를 거치지 않아 알림 설정이 없다. 없으면 이 계정에는 알림이 저장되지 않는다.
        if (!notificationSettingRepository.existsById(user.getId())) {
            notificationSettingRepository.save(NotificationSetting.initial(user.getId(), true));
            notificationTimingRepository.saveAll(NotificationTiming.initial(user.getId()));
        }
    }

    private User create() {
        User user = User.social(EMAIL, NICKNAME);
        user.verifyEmail(LocalDateTime.now());
        userRepository.save(user);
        log.info("개발용 테스트 계정을 만들었습니다: {} (id={})", EMAIL, user.getId());
        return user;
    }

    /** 개발용 테스트 계정의 사용자 ID. */
    @Transactional(readOnly = true)
    public long id() {
        return userRepository
                .findByEmail(EMAIL)
                .orElseThrow(() -> new IllegalStateException("개발용 테스트 계정이 없습니다."))
                .getId();
    }
}
