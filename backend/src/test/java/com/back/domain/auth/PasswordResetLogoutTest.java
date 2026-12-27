package com.back.domain.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.AdditionalAnswers.delegatesTo;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;

import com.back.domain.auth.config.RefreshTokenProperties;
import com.back.domain.auth.dto.PasswordResetConfirmRequest;
import com.back.domain.auth.repository.PasswordResetTokenRepository;
import com.back.domain.auth.repository.RefreshTokenRepository;
import com.back.domain.auth.service.AuthService;
import com.back.domain.auth.service.MailSendLimiter;
import com.back.domain.auth.service.PasswordResetService;
import com.back.domain.auth.support.MailLimits;
import com.back.domain.auth.support.RecordingEmailSender;
import com.back.domain.auth.support.RecordingMailConfig;
import com.back.domain.user.entity.User;
import com.back.domain.user.repository.SocialAccountRepository;
import com.back.domain.user.repository.UserRepository;
import com.back.global.exception.BusinessException;
import com.back.global.exception.ErrorCode;
import com.back.global.security.JwtProvider;
import com.back.support.IntegrationTest;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.util.UriComponentsBuilder;

/**
 * 비밀번호를 재설정하면 이미 로그인한 기기도, 하필 그때 로그인하거나 토큰을 다시 받던 기기도 모두 로그아웃되는지.
 *
 * <p>토큰은 커밋한 뒤에 지우므로, 다른 테스트와 달리 {@code @Transactional} 을 붙이지 않고 실제로 커밋한 뒤 직접 치운다.
 */
@IntegrationTest
@AutoConfigureMockMvc // 쓰지 않지만, 다른 메일 테스트와 설정을 똑같이 맞춰 컨텍스트를 함께 쓴다.
@Import(RecordingMailConfig.class)
class PasswordResetLogoutTest {

    private static final String PASSWORD = "Abcd123!";
    private static final String NEW_PASSWORD = "Newpw123!";

    @Autowired
    private AuthService authService;

    @Autowired
    private PasswordResetService passwordResetService;

    @Autowired
    private MailSendLimiter mailSendLimiter;

    @Autowired
    private RecordingEmailSender emailSender;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private SocialAccountRepository socialAccountRepository;

    @Autowired
    private RefreshTokenRepository refreshTokenRepository;

    @Autowired
    private PasswordResetTokenRepository passwordResetTokenRepository;

    @Autowired
    private RefreshTokenProperties refreshTokenProperties;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Autowired
    private JwtProvider jwtProvider;

    @Autowired
    private StringRedisTemplate redis;

    @Autowired
    private TransactionTemplate transactionTemplate;

    private String email;
    private long userId;

    @BeforeEach
    void setUp() {
        MailLimits.clear(redis);
        email = "logout-" + System.nanoTime() + "@example.com";
        userId = userRepository
                .save(User.withPassword(email, "지원", passwordEncoder.encode(PASSWORD)))
                .getId();
    }

    @AfterEach
    void tearDown() {
        refreshTokenRepository.deleteAllByUserId(userId);
        userRepository.deleteById(userId);
    }

    @Test
    @DisplayName("재설정하면 이미 로그인한 기기는 토큰을 다시 받을 수 없고, 새 비밀번호로는 로그인된다")
    void logsOutOtherDevices() {
        String otherDevice = login(authService, PASSWORD);

        resetPassword();

        assertCannotRefresh(otherDevice);
        assertThat(login(authService, NEW_PASSWORD)).isNotNull();
    }

    @Test
    @DisplayName("재설정이 커밋되기 직전에 옛 비밀번호로 로그인한 기기도 로그아웃된다")
    void loginJustBeforeCommit() {
        AtomicReference<String> oldLogin = new AtomicReference<>();

        transactionTemplate.executeWithoutResult(status -> {
            resetPassword();
            // 아직 커밋 전이라 다른 연결에서는 옛 비밀번호가 맞다.
            oldLogin.set(CompletableFuture.supplyAsync(() -> login(authService, PASSWORD))
                    .orTimeout(20, TimeUnit.SECONDS)
                    .join());
        });

        assertCannotRefresh(oldLogin.get());
    }

    @Test
    @DisplayName("옛 비밀번호를 확인한 바로 뒤에 재설정이 끝나면, 그 로그인은 실패하고 토큰도 남지 않는다")
    void loginOverlappingReset() {
        AuthService slowLogin = authService(userRepository, new PasswordEncoder() {
            @Override
            public String encode(CharSequence rawPassword) {
                return passwordEncoder.encode(rawPassword);
            }

            @Override
            public boolean matches(CharSequence rawPassword, String encodedPassword) {
                boolean matches = passwordEncoder.matches(rawPassword, encodedPassword);
                resetPassword();
                return matches;
            }
        });

        assertThatThrownBy(() -> login(slowLogin, PASSWORD))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.INVALID_CREDENTIALS));
        assertNoRefreshTokens();
    }

    @Test
    @DisplayName("토큰을 다시 받는 도중에 재설정이 끝나면, 새로 받은 토큰도 남지 않는다")
    void refreshOverlappingReset() {
        String otherDevice = login(authService, PASSWORD);
        UserRepository slowRepository = mock(UserRepository.class, delegatesTo(userRepository));
        doAnswer(invocation -> {
                    Optional<User> beforeReset = userRepository.findById(userId);
                    resetPassword();
                    return beforeReset;
                })
                .when(slowRepository)
                .findById(anyLong());

        try {
            authService(slowRepository, passwordEncoder).refresh(otherDevice);
        } catch (BusinessException e) {
            assertThat(e.getErrorCode()).isEqualTo(ErrorCode.INVALID_REFRESH_TOKEN);
        }

        assertNoRefreshTokens();
    }

    @Test
    @DisplayName("재설정할 때 Redis 가 끊겨 토큰을 지우지 못해도, Redis 가 돌아온 뒤 옛 기기는 토큰을 다시 받을 수 없다")
    void redisFailureWhileDeletingTokens() {
        String otherDevice = login(authService, PASSWORD);
        RefreshTokenRepository disconnected = mock(RefreshTokenRepository.class);
        doThrow(new RedisConnectionFailureException("연결 끊김")).when(disconnected).deleteAllByUserId(userId);
        PasswordResetService resetWithoutRedis = new PasswordResetService(
                userRepository,
                passwordResetTokenRepository,
                disconnected,
                emailSender,
                mailSendLimiter,
                passwordEncoder,
                "http://localhost:3000");

        // 비밀번호는 바뀌었으므로 오류 없이 끝난다.
        transactionTemplate.executeWithoutResult(status -> resetPassword(resetWithoutRedis));

        // 옛 토큰이 Redis 에 정말 남아 있는데도 쓸 수 없어야 한다.
        assertThat(redis.opsForSet().members("auth:refresh-user:" + userId)).hasSize(1);
        assertCannotRefresh(otherDevice);
        assertCannotRefresh(otherDevice);

        String newLogin = login(authService, NEW_PASSWORD);
        String rotated = authService.refresh(newLogin).refreshToken();
        assertThat(authService.refresh(rotated).refreshToken()).isNotNull();
    }

    private AuthService authService(UserRepository users, PasswordEncoder encoder) {
        return new AuthService(
                users, socialAccountRepository, encoder, jwtProvider, refreshTokenRepository, refreshTokenProperties);
    }

    private String login(AuthService service, String password) {
        return service.login(email, password).tokens().refreshToken();
    }

    private void resetPassword() {
        resetPassword(passwordResetService);
    }

    private void resetPassword(PasswordResetService service) {
        service.sendResetLink(email, "127.0.0.1");
        String token = UriComponentsBuilder.fromUriString(emailSender.lastLink(email))
                .build()
                .getQueryParams()
                .getFirst("token");
        service.confirm(new PasswordResetConfirmRequest(token, NEW_PASSWORD, NEW_PASSWORD));
    }

    private void assertCannotRefresh(String refreshToken) {
        assertThatThrownBy(() -> authService.refresh(refreshToken))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.INVALID_REFRESH_TOKEN));
    }

    private void assertNoRefreshTokens() {
        assertThat(redis.opsForSet().members("auth:refresh-user:" + userId)).isEmpty();
    }
}
