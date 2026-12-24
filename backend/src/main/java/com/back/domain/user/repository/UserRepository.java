package com.back.domain.user.repository;

import com.back.domain.user.entity.User;
import jakarta.persistence.LockModeType;
import java.time.LocalDateTime;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.transaction.annotation.Transactional;

public interface UserRepository extends JpaRepository<User, Long> {

    Optional<User> findByEmail(String email);

    boolean existsByEmail(String email);

    /** 회원 행을 잠그고 읽는다. 같은 회원의 요청을 한 줄로 세울 때 트랜잭션의 첫 조회로 부른다. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<User> findWithLockById(Long id);

    /** 지금 DB 에 있는 비밀번호 해시. 이미 읽어 둔 엔티티가 아니라 DB 의 값을 다시 본다. */
    @Query("select u.passwordHash from User u where u.id = :userId")
    Optional<String> findPasswordHashById(long userId);

    /** 가입한 소셜({@code KAKAO}, {@code NAVER}, {@code GOOGLE}). 이메일로 가입했으면 빈 값. */
    @Query(
            value = "select provider from social_accounts where user_id = :userId order by id limit 1",
            nativeQuery = true)
    Optional<String> findSocialProvider(long userId);

    /**
     * 인증된 번호를 저장한다. 번호 칸만 고쳐서, 그사이 바뀐 비밀번호나 닉네임을 옛 값으로 되돌리지 않는다.
     *
     * @return 고친 회원 수. 그런 회원이 없으면 0
     */
    @Modifying(clearAutomatically = true)
    @Transactional
    @Query("update User u set u.phoneNumber = :phoneNumber, u.phoneVerifiedAt = :verifiedAt where u.id = :userId")
    int saveVerifiedPhone(long userId, String phoneNumber, LocalDateTime verifiedAt);
}
