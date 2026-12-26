package com.back.domain.user.entity;

import com.back.global.entity.BaseEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.LocalDateTime;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.DynamicUpdate;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/**
 * 회원 한 명.
 *
 * <p>다른 도메인은 이 엔티티 대신 {@code userId} 값만 들고 있는다. 로그인한 사용자 ID는 컨트롤러에서 {@code @AuthenticationPrincipal
 * LoginUser}로 받는다.
 *
 * <p>닉네임 규칙(12자, 공백 불가)은 DB 의 CHECK 도 막지만, 알맞은 오류 문구를 주려고 가입 요청에서 먼저 검사한다.
 *
 * <p>바뀐 칸만 저장한다({@code @DynamicUpdate}). 모든 칸을 저장하면, 닉네임을 바꾸는 사이에 비밀번호가 바뀌었을 때 옛 비밀번호로 되돌려 버린다.
 */
@Getter
@Entity
@DynamicUpdate
@Table(name = "users")
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class User extends BaseEntity {

    public static final int NICKNAME_MAX_LENGTH = 12;

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "email", nullable = false, unique = true)
    private String email;

    @Column(name = "nickname", nullable = false, length = NICKNAME_MAX_LENGTH)
    private String nickname;

    /** 비밀번호 해시. 소셜로 가입했으면 없다. */
    @Column(name = "password_hash")
    private String passwordHash;

    @Column(name = "email_verified_at")
    private LocalDateTime emailVerifiedAt;

    @Column(name = "phone_number", length = 20)
    private String phoneNumber;

    @Column(name = "phone_verified_at")
    private LocalDateTime phoneVerifiedAt;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "theme", nullable = false, length = 10)
    private Theme theme;

    /** 외부 AI 처리에 동의한 시각. 동의하지 않았으면 없다. */
    @Column(name = "ai_consent_at")
    private LocalDateTime aiConsentAt;

    private User(String email, String nickname, String passwordHash) {
        this.email = email;
        this.nickname = nickname;
        this.passwordHash = passwordHash;
        this.theme = Theme.LIGHT;
    }

    /** 이메일로 가입한 회원. 비밀번호는 해시한 값을 받는다. */
    public static User withPassword(String email, String nickname, String passwordHash) {
        if (passwordHash == null || passwordHash.isBlank()) {
            throw new IllegalArgumentException("이메일 가입 회원은 비밀번호 해시가 있어야 합니다.");
        }
        return new User(email, nickname, passwordHash);
    }

    /** 소셜로 가입한 회원. 비밀번호가 없다. */
    public static User social(String email, String nickname) {
        return new User(email, nickname, null);
    }

    /** 이메일 인증을 마친 시각을 적는다. */
    public void verifyEmail(LocalDateTime verifiedAt) {
        this.emailVerifiedAt = verifiedAt;
    }

    /** 외부 AI 처리에 동의한 시각을 적는다. 이미 동의했으면 처음 시각을 그대로 둔다. */
    public void consentToAi(LocalDateTime consentedAt) {
        if (aiConsentAt == null) {
            this.aiConsentAt = consentedAt;
        }
    }

    /** 닉네임을 바꾼다. 규칙은 요청에서 먼저 검사한다. */
    public void changeNickname(String newNickname) {
        this.nickname = newNickname;
    }

    /** 화면 설정(밝은·어두운 화면)을 바꾼다. */
    public void changeTheme(Theme newTheme) {
        this.theme = newTheme;
    }

    /** 비밀번호를 바꾼다. 해시한 값을 받는다. 소셜 계정에 비밀번호를 새로 만들 때는 쓰지 않는다. */
    public void changePassword(String newPasswordHash) {
        if (!hasPassword()) {
            throw new IllegalStateException("소셜 가입 회원은 비밀번호를 바꿀 수 없습니다.");
        }
        if (newPasswordHash == null || newPasswordHash.isBlank()) {
            throw new IllegalArgumentException("비밀번호 해시가 있어야 합니다.");
        }
        this.passwordHash = newPasswordHash;
    }

    public boolean isEmailVerified() {
        return emailVerifiedAt != null;
    }

    public boolean isPhoneVerified() {
        return phoneVerifiedAt != null;
    }

    public boolean hasPassword() {
        return passwordHash != null;
    }
}
