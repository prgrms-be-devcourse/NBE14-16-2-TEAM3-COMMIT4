package com.back.domain.auth.service;

import com.back.domain.auth.config.RefreshTokenProperties;
import com.back.domain.auth.repository.RefreshTokenRepository;
import com.back.domain.auth.repository.RefreshTokenRepository.RefreshSession;
import com.back.domain.user.entity.User;
import com.back.domain.user.repository.SocialAccountRepository;
import com.back.domain.user.repository.UserRepository;
import com.back.global.exception.BusinessException;
import com.back.global.exception.ErrorCode;
import com.back.global.security.JwtProvider;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

/**
 * 로그인, 토큰 다시 받기, 로그아웃 (명세 1-3, 1-4, 1-5).
 *
 * <p>Access 토큰은 JWT, Refresh 토큰은 아무 뜻 없는 무작위 문자열이다. Refresh 토큰은 Redis 에 두고, 쓰면 새것으로 바꾼다.
 *
 * <p>일부러 {@code @Transactional} 을 붙이지 않는다. 트랜잭션 안에서는 MySQL 이 처음 읽은 때의 값을 계속 보여 줘서, {@link #login} 이 그
 * 사이 바뀐 비밀번호를 알아챌 수 없다.
 */
@Service
public class AuthService {

    private static final int REFRESH_TOKEN_BYTES = 32;

    /** 쓴 Refresh 토큰을 더 받아 주는 시간. 탭들이 거의 같은 때 다시 받는 경우만 덮을 만큼 짧게 둔다. */
    public static final Duration REFRESH_REUSE_GRACE = Duration.ofSeconds(10);

    private final UserRepository userRepository;
    private final SocialAccountRepository socialAccountRepository;
    private final PasswordEncoder passwordEncoder;
    private final JwtProvider jwtProvider;
    private final RefreshTokenRepository refreshTokenRepository;
    private final RefreshTokenProperties refreshTokenProperties;
    private final SecureRandom secureRandom = new SecureRandom();

    /** 없는 이메일일 때도 비밀번호 검사에 드는 시간을 똑같이 쓰려고 미리 만들어 둔 해시. */
    private final String dummyPasswordHash;

    public AuthService(
            UserRepository userRepository,
            SocialAccountRepository socialAccountRepository,
            PasswordEncoder passwordEncoder,
            JwtProvider jwtProvider,
            RefreshTokenRepository refreshTokenRepository,
            RefreshTokenProperties refreshTokenProperties) {
        this.userRepository = userRepository;
        this.socialAccountRepository = socialAccountRepository;
        this.passwordEncoder = passwordEncoder;
        this.jwtProvider = jwtProvider;
        this.refreshTokenRepository = refreshTokenRepository;
        this.refreshTokenProperties = refreshTokenProperties;
        this.dummyPasswordHash = passwordEncoder.encode("dummy-password-for-timing");
    }

    /**
     * 이메일과 비밀번호로 로그인한다.
     *
     * @throws BusinessException 이메일이나 비밀번호가 틀리면 {@link ErrorCode#INVALID_CREDENTIALS}, 소셜로 가입한 계정이면 {@link
     *     ErrorCode#SOCIAL_ACCOUNT}
     */
    public LoginResult login(String email, String password) {
        User user = userRepository.findByEmail(normalizeEmail(email)).orElse(null);
        if (user == null) {
            // 어느 쪽이 틀렸는지 응답 시간으로도 알 수 없게 같은 검사를 한 번 한다.
            passwordEncoder.matches(password, dummyPasswordHash);
            throw new BusinessException(ErrorCode.INVALID_CREDENTIALS);
        }
        if (!user.hasPassword()) {
            throw new BusinessException(
                    ErrorCode.SOCIAL_ACCOUNT,
                    socialAccountRepository
                            .findFirstByUserIdOrderById(user.getId())
                            .map(account ->
                                    Map.of("provider", account.getProvider().name()))
                            .orElse(Map.of()));
        }
        if (!passwordEncoder.matches(password, user.getPasswordHash())) {
            throw new BusinessException(ErrorCode.INVALID_CREDENTIALS);
        }
        IssuedTokens tokens = issueTokensIfPasswordUnchanged(user)
                .orElseThrow(() -> new BusinessException(ErrorCode.INVALID_CREDENTIALS));
        return new LoginResult(tokens, user);
    }

    /**
     * Refresh 토큰으로 새 Access 토큰과 새 Refresh 토큰을 준다. 쓴 Refresh 토큰은 {@link #REFRESH_REUSE_GRACE} 뒤에 무효가 된다.
     *
     * <p>바로 지우지 않는 것은 탭 여러 개가 같은 쿠키로 동시에 다시 받을 때, 늦은 탭이 로그아웃되지 않게 하려는 것이다.
     *
     * <p>토큰을 만든 뒤 비밀번호가 바뀌었으면 받지 않는다. 비밀번호를 바꿀 때 토큰을 모두 지우지만, 그때 Redis 가 끊겨 지우지 못했어도 옛 기기가 로그인을
     * 이어 가지 못하게 하려는 것이다.
     *
     * @throws BusinessException 토큰이 없거나, 만료됐거나, 이미 썼거나, 회원이 없거나, 비밀번호가 바뀌었으면 {@link ErrorCode#INVALID_REFRESH_TOKEN}
     */
    public IssuedTokens refresh(String refreshToken) {
        if (refreshToken == null || refreshToken.isBlank()) {
            throw new BusinessException(ErrorCode.INVALID_REFRESH_TOKEN);
        }
        String newRefreshToken = newRefreshToken();
        RefreshSession session = refreshTokenRepository
                .rotate(refreshToken, newRefreshToken, refreshTokenProperties.ttl(), REFRESH_REUSE_GRACE)
                .orElseThrow(() -> new BusinessException(ErrorCode.INVALID_REFRESH_TOKEN));
        boolean valid = userRepository
                .findById(session.userId())
                .filter(user -> passwordStamp(user).equals(session.passwordStamp()))
                .isPresent();
        if (!valid) {
            refreshTokenRepository.consume(newRefreshToken);
            throw new BusinessException(ErrorCode.INVALID_REFRESH_TOKEN);
        }
        return new IssuedTokens(jwtProvider.createAccessToken(session.userId()), newRefreshToken);
    }

    /** 이 기기의 Refresh 토큰을 지운다. 토큰이 없거나 이미 무효여도 성공으로 본다. */
    public void logout(String refreshToken) {
        if (refreshToken != null && !refreshToken.isBlank()) {
            refreshTokenRepository.consume(refreshToken);
        }
    }

    /** Access 토큰과 Refresh 토큰을 새로 만든다. 가입하자마자 로그인시킬 때도 쓴다. */
    public IssuedTokens issueTokens(User user) {
        String refreshToken = newRefreshToken();
        refreshTokenRepository.save(refreshToken, user.getId(), passwordStamp(user), refreshTokenProperties.ttl());
        return new IssuedTokens(jwtProvider.createAccessToken(user.getId()), refreshToken);
    }

    /**
     * 지금 비밀번호를 가리키는 표식. 비밀번호가 바뀌면 달라진다. 비밀번호 해시를 Redis 에 그대로 두지 않으려고 한 번 더 해시한다. 비밀번호가 없는 소셜 계정은 빈
     * 문자열이다.
     */
    private static String passwordStamp(User user) {
        if (!user.hasPassword()) {
            return "";
        }
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(user.getPasswordHash().getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 을 쓸 수 없습니다.", e);
        }
    }

    /**
     * 토큰을 만들되, {@code user} 를 읽은 뒤 비밀번호가 바뀌었으면 토큰을 버리고 빈 값을 돌려준다.
     *
     * <p>토큰을 저장한 뒤 비밀번호가 그대로인지 다시 본다. 비밀번호를 확인하고 토큰을 저장하는 사이에 비밀번호가 바뀌면, 모두 로그아웃시킨 뒤에 옛 비밀번호로
     * 만든 토큰이 남기 때문이다. 비밀번호를 바꾸는 쪽은 커밋한 뒤에 토큰을 지우므로, 여기서 옛 값이 보이면 이 토큰도 곧 지워진다.
     */
    public Optional<IssuedTokens> issueTokensIfPasswordUnchanged(User user) {
        IssuedTokens tokens = issueTokens(user);
        boolean unchanged = userRepository
                .findPasswordHashById(user.getId())
                .filter(hash -> hash.equals(user.getPasswordHash()))
                .isPresent();
        if (!unchanged) {
            refreshTokenRepository.consume(tokens.refreshToken());
            return Optional.empty();
        }
        return Optional.of(tokens);
    }

    private String newRefreshToken() {
        byte[] bytes = new byte[REFRESH_TOKEN_BYTES];
        secureRandom.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    /** 이메일은 앞뒤 공백을 빼고 소문자로 비교한다. 가입(CM4-22)도 같은 모양으로 저장해야 한다. */
    public static String normalizeEmail(String email) {
        return email.strip().toLowerCase(Locale.ROOT);
    }

    public record IssuedTokens(String accessToken, String refreshToken) {}

    public record LoginResult(IssuedTokens tokens, User user) {}
}
