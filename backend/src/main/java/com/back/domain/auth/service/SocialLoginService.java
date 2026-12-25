package com.back.domain.auth.service;

import com.back.domain.auth.dto.SignupRequest;
import com.back.domain.auth.dto.SocialSignupRequest;
import com.back.domain.auth.repository.SocialSignupTokenRepository;
import com.back.domain.auth.repository.SocialSignupTokenRepository.PendingSignup;
import com.back.domain.auth.service.AuthService.LoginResult;
import com.back.domain.auth.social.SocialClient;
import com.back.domain.auth.social.SocialProfile;
import com.back.domain.user.entity.SocialAccount;
import com.back.domain.user.entity.SocialProvider;
import com.back.domain.user.entity.User;
import com.back.domain.user.repository.SocialAccountRepository;
import com.back.domain.user.repository.UserRepository;
import com.back.global.exception.BusinessException;
import com.back.global.exception.ErrorCode;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Base64;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 소셜 로그인과 소셜 가입 마치기 (명세 1-6, 1-7).
 *
 * <p>처음 온 사용자는 바로 가입시키지 않고 가입 토큰을 준다. 약관 동의와 닉네임을 받아 {@link #signup}에서 가입을 끝낸다.
 */
@Service
@RequiredArgsConstructor
public class SocialLoginService {

    /** 가입 토큰 유효 시간. 명세 1-6 (제안). */
    static final Duration SIGNUP_TOKEN_TTL = Duration.ofMinutes(10);

    private static final int SIGNUP_TOKEN_BYTES = 32;

    /** DB 의 시각은 한국 시간으로 저장한다 (명세 정할 것 17). */
    private static final ZoneId KOREA = ZoneId.of("Asia/Seoul");

    private static final Pattern NICKNAME = Pattern.compile(SignupRequest.NICKNAME_RULE);

    private final SocialClient socialClient;
    private final SocialAccountRepository socialAccountRepository;
    private final UserRepository userRepository;
    private final SocialSignupTokenRepository signupTokenRepository;
    private final UserRegistrar userRegistrar;
    private final AuthService authService;
    private final SignupService signupService;
    private final SecureRandom secureRandom = new SecureRandom();

    /** 소셜 로그인 결과. */
    public sealed interface SocialLoginResult {

        /** 이미 가입한 사용자라 로그인했다. */
        record LoggedIn(LoginResult login) implements SocialLoginResult {}

        /**
         * 처음 온 사용자라 가입을 마쳐야 한다. suggestedNickname 은 규칙에 맞는 것이 없으면 null. emailVerificationRequired 면 이메일 코드도
         * 받아야 한다.
         */
        record SignupRequired(
                String signupToken, String email, String suggestedNickname, boolean emailVerificationRequired)
                implements SocialLoginResult {}
    }

    /**
     * 인가 코드로 로그인한다. 소셜 쪽과 통신하는 동안 DB 연결을 쥐지 않도록 트랜잭션을 걸지 않는다.
     *
     * @throws BusinessException 소셜 쪽이 코드를 받아 주지 않으면 {@link ErrorCode#SOCIAL_AUTH_FAILED}. 처음 온 사용자인데 이메일을 쓸 수 없으면
     *     {@link #requireUsableEmail} 참고
     */
    public SocialLoginResult login(
            SocialProvider provider, String authorizationCode, String redirectUri, String state) {
        SocialProfile profile = socialClient.fetchProfile(provider, authorizationCode, redirectUri, state);
        Optional<User> user = socialAccountRepository
                .findExact(provider, profile.providerUserId())
                .flatMap(account -> userRepository.findById(account.getUserId()));
        if (user.isPresent()) {
            return new SocialLoginResult.LoggedIn(new LoginResult(authService.issueTokens(user.get()), user.get()));
        }

        String email = requireUsableEmail(profile);
        String signupToken = newSignupToken();
        signupTokenRepository.save(
                signupToken,
                new PendingSignup(provider, profile.providerUserId(), email, profile.emailVerified()),
                SIGNUP_TOKEN_TTL);
        return new SocialLoginResult.SignupRequired(
                signupToken, email, suggestNickname(profile.nickname()), !profile.emailVerified());
    }

    /**
     * 약관과 닉네임을 받아 가입을 끝내고 바로 로그인시킨다.
     *
     * @throws BusinessException 필수 약관에 동의하지 않았으면 {@link ErrorCode#REQUIRED_TERMS_NOT_AGREED}, 가입 토큰이 없거나 만료됐으면 {@link
     *     ErrorCode#INVALID_SIGNUP_TOKEN}, 그사이 같은 이메일이나 소셜 계정으로 가입했으면 {@link ErrorCode#EMAIL_ALREADY_EXISTS}, 인증되지 않은
     *     이메일인데 코드가 없거나 틀리면 {@link ErrorCode#INVALID_VERIFICATION_CODE}, 만료됐으면 {@link
     *     ErrorCode#VERIFICATION_CODE_EXPIRED}
     */
    @Transactional
    public LoginResult signup(SocialSignupRequest request) {
        UserRegistrar.requireTerms(request.agreements());
        String signupToken = request.signupToken();
        if (signupToken == null || signupToken.isBlank()) {
            throw new BusinessException(ErrorCode.INVALID_SIGNUP_TOKEN);
        }
        PendingSignup pending = signupTokenRepository
                .find(signupToken)
                .orElseThrow(() -> new BusinessException(ErrorCode.INVALID_SIGNUP_TOKEN));
        if (userRepository.existsByEmail(pending.email())) {
            throw new BusinessException(ErrorCode.EMAIL_ALREADY_EXISTS);
        }

        // 제공자가 인증해 주지 않은 이메일은 본인 것인지 코드로 확인한다. 남의 이메일로 가입해 주인이 가입하지 못하는 일을 막는다.
        if (!pending.emailVerified()) {
            requireEmailCode(pending.email(), request.emailCode());
        }

        LocalDateTime now = LocalDateTime.now(KOREA);
        User newUser = User.social(pending.email(), request.nickname());
        newUser.verifyEmail(now);
        User user = userRegistrar.register(newUser, request.agreements(), now);
        try {
            socialAccountRepository.saveAndFlush(
                    new SocialAccount(user.getId(), pending.provider(), pending.providerUserId()));
        } catch (DataIntegrityViolationException e) {
            // 소셜 쪽에서 이메일을 바꾼 뒤 두 창에서 따로 가입을 마친 경우. 이메일은 다르지만 소셜 계정이 같다.
            if (UserRegistrar.violates(e, "uk_social_accounts_provider")) {
                throw new BusinessException(ErrorCode.EMAIL_ALREADY_EXISTS);
            }
            throw e;
        }

        // 저장이 모두 끝난 뒤에 지운다. 저장에 실패하면 같은 토큰으로 다시 가입할 수 있다.
        signupTokenRepository.delete(signupToken);
        if (!pending.emailVerified()) {
            signupService.discardEmailCode(pending.email());
        }
        return new LoginResult(authService.issueTokens(user), user);
    }

    private void requireEmailCode(String email, String emailCode) {
        if (emailCode == null || emailCode.isBlank()) {
            throw new BusinessException(ErrorCode.INVALID_VERIFICATION_CODE);
        }
        signupService.verifyEmailCode(email, emailCode);
    }

    /**
     * 새로 가입할 때 쓸 이메일을 정한다. 이미 가입한 이메일이어도 계정을 합치지 않는다.
     *
     * <p>TODO: 팀이 정하면 여기를 고친다 (명세 정할 것 3: 이메일이 없을 때, 같은 이메일로 이미 가입했을 때).
     *
     * @throws BusinessException 이메일을 받지 못했으면 {@link ErrorCode#SOCIAL_EMAIL_REQUIRED}, 이메일로 가입한 계정이 있으면 {@link
     *     ErrorCode#EMAIL_REGISTERED_WITH_PASSWORD}, 다른 소셜로 가입한 계정이 있으면 {@link
     *     ErrorCode#EMAIL_REGISTERED_WITH_SOCIAL}
     */
    private String requireUsableEmail(SocialProfile profile) {
        if (profile.email() == null) {
            throw new BusinessException(ErrorCode.SOCIAL_EMAIL_REQUIRED);
        }
        String email = AuthService.normalizeEmail(profile.email());
        Optional<User> registered = userRepository.findByEmail(email);
        if (registered.isPresent()) {
            if (registered.get().hasPassword()) {
                throw new BusinessException(ErrorCode.EMAIL_REGISTERED_WITH_PASSWORD);
            }
            throw new BusinessException(
                    ErrorCode.EMAIL_REGISTERED_WITH_SOCIAL,
                    socialAccountRepository
                            .findFirstByUserIdOrderById(registered.get().getId())
                            .map(account ->
                                    Map.of("provider", account.getProvider().name()))
                            .orElse(Map.of()));
        }
        return email;
    }

    /** 소셜 닉네임에서 공백을 빼고 12자로 자른다. 그래도 닉네임 규칙에 맞지 않으면 null. */
    static String suggestNickname(String socialNickname) {
        if (socialNickname == null) {
            return null;
        }
        String compact = socialNickname.replaceAll("(?U)\\s", "");
        int end = Math.min(compact.length(), User.NICKNAME_MAX_LENGTH);
        // 이모지처럼 두 칸을 쓰는 글자의 가운데를 자르지 않는다.
        if (end < compact.length() && end > 0 && Character.isHighSurrogate(compact.charAt(end - 1))) {
            end--;
        }
        String nickname = compact.substring(0, end);
        return NICKNAME.matcher(nickname).matches() ? nickname : null;
    }

    private String newSignupToken() {
        byte[] bytes = new byte[SIGNUP_TOKEN_BYTES];
        secureRandom.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }
}
