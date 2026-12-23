package com.back.domain.user.entity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.back.domain.user.repository.UserRepository;
import com.back.support.IntegrationTest;
import jakarta.persistence.EntityManager;
import java.time.LocalDateTime;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.transaction.annotation.Transactional;

/** User 엔티티가 실제 MySQL 의 users 테이블과 맞는지 확인한다. */
@IntegrationTest
@Transactional
class UserTest {

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private EntityManager em;

    @Test
    @DisplayName("이메일 가입 회원을 저장하고 다시 읽는다")
    void saveAndRead() {
        User saved = userRepository.save(User.withPassword("a@example.com", "인규", "hash"));
        em.flush();
        em.clear();

        User found = userRepository.findByEmail("a@example.com").orElseThrow();
        assertThat(found.getId()).isEqualTo(saved.getId());
        assertThat(found.getNickname()).isEqualTo("인규");
        assertThat(found.hasPassword()).isTrue();
        assertThat(found.getTheme()).isEqualTo(Theme.LIGHT);
        assertThat(found.isEmailVerified()).isFalse();
        assertThat(found.isPhoneVerified()).isFalse();
        assertThat(found.getCreatedAt()).isNotNull();
        assertThat(found.getUpdatedAt()).isNotNull();
    }

    @Test
    @DisplayName("소셜 가입 회원은 비밀번호 없이 저장된다")
    void social() {
        userRepository.save(User.social("s@example.com", "소셜"));
        em.flush();
        em.clear();

        assertThat(userRepository.findByEmail("s@example.com").orElseThrow().hasPassword())
                .isFalse();
    }

    @Test
    @DisplayName("이메일 인증 시각을 적으면 인증된 회원이 된다")
    void verifyEmail() {
        User user = userRepository.save(User.withPassword("v@example.com", "인증", "hash"));
        user.verifyEmail(LocalDateTime.of(2026, 12, 22, 10, 0));
        em.flush();
        em.clear();

        assertThat(userRepository.findById(user.getId()).orElseThrow().isEmailVerified())
                .isTrue();
    }

    @Test
    @DisplayName("같은 이메일로는 두 번 저장할 수 없다")
    void duplicateEmail() {
        userRepository.save(User.withPassword("dup@example.com", "하나", "hash"));
        em.flush();
        assertThat(userRepository.existsByEmail("dup@example.com")).isTrue();

        assertThatThrownBy(() -> {
                    userRepository.save(User.withPassword("dup@example.com", "둘", "hash"));
                    em.flush();
                })
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    @DisplayName("닉네임에 공백이 있으면 DB 가 막는다")
    void nicknameWithSpace() {
        assertThatThrownBy(() -> {
                    userRepository.save(User.withPassword("sp@example.com", "공 백", "hash"));
                    em.flush();
                })
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    @DisplayName("이메일 가입 회원은 비밀번호 해시가 있어야 한다")
    void passwordRequired() {
        assertThatThrownBy(() -> User.withPassword("p@example.com", "비번", " "))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
