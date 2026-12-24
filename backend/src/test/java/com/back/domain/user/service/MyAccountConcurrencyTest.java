package com.back.domain.user.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;

import com.back.domain.auth.repository.PasswordResetTokenRepository;
import com.back.domain.auth.repository.RefreshTokenRepository;
import com.back.domain.auth.service.AuthService;
import com.back.domain.career.service.CareerProfileService;
import com.back.domain.user.dto.PasswordChangeRequest;
import com.back.domain.user.entity.User;
import com.back.domain.user.repository.UserRepository;
import com.back.global.exception.BusinessException;
import com.back.global.exception.ErrorCode;
import com.back.support.IntegrationTest;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.transaction.support.TransactionTemplate;

/** 계정을 동시에 바꿀 때 서로 덮어쓰지 않는지. 실제로 커밋해야 해서 {@code @Transactional} 없이 직접 치운다. */
@IntegrationTest
@AutoConfigureMockMvc // 쓰지 않지만, 다른 API 테스트와 설정을 똑같이 맞춰 컨텍스트를 함께 쓴다.
class MyAccountConcurrencyTest {

    private static final String PASSWORD = "Abcd123!";
    private static final String RESET_PASSWORD = "Reset123!";

    @Autowired
    private MyAccountService myAccountService;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Autowired
    private TransactionTemplate transactionTemplate;

    @Autowired
    private AuthService authService;

    @Autowired
    private CareerProfileService careerProfileService;

    @Autowired
    private RefreshTokenRepository refreshTokenRepository;

    @Autowired
    private PasswordResetTokenRepository passwordResetTokenRepository;

    private String email;
    private long userId;

    @BeforeEach
    void setUp() {
        email = "concurrent-" + System.nanoTime() + "@example.com";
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
    @DisplayName("닉네임을 바꾸는 사이에 비밀번호가 바뀌어도 옛 비밀번호로 되돌리지 않는다")
    void nicknameDoesNotRevertPassword() {
        transactionTemplate.executeWithoutResult(status -> {
            User user = userRepository.findById(userId).orElseThrow();
            CompletableFuture.runAsync(() -> changePasswordDirectly(RESET_PASSWORD))
                    .orTimeout(20, TimeUnit.SECONDS)
                    .join();
            user.changeNickname("새이름");
        });

        User saved = userRepository.findById(userId).orElseThrow();
        assertThat(saved.getNickname()).isEqualTo("새이름");
        assertThat(passwordEncoder.matches(RESET_PASSWORD, saved.getPasswordHash()))
                .isTrue();
    }

    @Test
    @DisplayName("재설정이 커밋되는 중에 옛 비밀번호로 바꾸려 하면, 재설정한 비밀번호를 덮어쓰지 않고 거절한다")
    void oldPasswordCannotOverwriteReset() throws Exception {
        AtomicReference<CompletableFuture<ErrorCode>> change = new AtomicReference<>();

        transactionTemplate.executeWithoutResult(status -> {
            User user = userRepository.findById(userId).orElseThrow();
            user.changePassword(passwordEncoder.encode(RESET_PASSWORD));
            userRepository.flush();
            change.set(CompletableFuture.supplyAsync(this::changeWithOldPassword));
            // 옛 비밀번호로 보낸 요청이 회원을 읽는 데까지 가도록 잠깐 기다린다.
            sleep(1_500);
        });

        assertThat(change.get().get(20, TimeUnit.SECONDS)).isEqualTo(ErrorCode.WRONG_CURRENT_PASSWORD);
        String hash = userRepository.findPasswordHashById(userId).orElseThrow();
        assertThat(passwordEncoder.matches(RESET_PASSWORD, hash)).isTrue();
    }

    @Test
    @DisplayName("Redis 가 끊겨 옛 토큰을 지우지 못해도 비밀번호는 바뀌고, 다른 기기는 토큰을 다시 받을 수 없다")
    void redisFailureWhileDeletingTokens() {
        String otherDevice = login();
        PasswordResetTokenRepository links = mock(PasswordResetTokenRepository.class);
        doThrow(new RedisConnectionFailureException("연결 끊김")).when(links).deleteByUserId(userId);
        RefreshTokenRepository tokens = mock(RefreshTokenRepository.class);
        doThrow(new RedisConnectionFailureException("연결 끊김")).when(tokens).deleteAllByUserId(userId);

        String thisDevice = service(tokens, links, authService)
                .changePassword(userId, changeTo(RESET_PASSWORD))
                .orElseThrow()
                .refreshToken();

        assertThatThrownBy(() -> authService.refresh(otherDevice))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.INVALID_REFRESH_TOKEN));
        assertThat(authService.refresh(thisDevice).refreshToken()).isNotNull();
    }

    @Test
    @DisplayName("Redis 가 끊겨 새 토큰을 만들지 못하면, 비밀번호는 바뀌고 새 토큰은 주지 않는다")
    void redisFailureWhileIssuingTokens() {
        AuthService disconnected = mock(AuthService.class);
        doThrow(new RedisConnectionFailureException("연결 끊김")).when(disconnected).issueTokensIfPasswordUnchanged(any());

        assertThat(service(refreshTokenRepository, passwordResetTokenRepository, disconnected)
                        .changePassword(userId, changeTo(RESET_PASSWORD)))
                .isEmpty();

        String hash = userRepository.findPasswordHashById(userId).orElseThrow();
        assertThat(passwordEncoder.matches(RESET_PASSWORD, hash)).isTrue();
    }

    private MyAccountService service(
            RefreshTokenRepository tokens, PasswordResetTokenRepository links, AuthService auth) {
        return new MyAccountService(
                userRepository, tokens, links, auth, careerProfileService, passwordEncoder, transactionTemplate);
    }

    private String login() {
        return authService.login(email, PASSWORD).tokens().refreshToken();
    }

    private static PasswordChangeRequest changeTo(String newPassword) {
        return new PasswordChangeRequest(PASSWORD, newPassword, newPassword);
    }

    /** 옛 비밀번호로 바꿔 본다. 성공하면 null. */
    private ErrorCode changeWithOldPassword() {
        try {
            myAccountService.changePassword(userId, new PasswordChangeRequest(PASSWORD, "Attack123!", "Attack123!"));
            return null;
        } catch (BusinessException e) {
            return e.getErrorCode();
        }
    }

    private void changePasswordDirectly(String password) {
        transactionTemplate.executeWithoutResult(status ->
                userRepository.findById(userId).orElseThrow().changePassword(passwordEncoder.encode(password)));
    }

    private static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }
}
