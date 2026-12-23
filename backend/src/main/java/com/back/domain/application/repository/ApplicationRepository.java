package com.back.domain.application.repository;

import com.back.domain.application.entity.Application;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface ApplicationRepository extends JpaRepository<Application, Long> {

    /**
     * 사용자 행을 트랜잭션이 끝날 때까지 잠근다. 같은 사용자의 담기가 한 번에 하나씩 처리되어 같은 공고의 지원이 두 번 생기지 않는다.
     *
     * <p>트랜잭션의 첫 조회여야 한다. 다른 조회를 먼저 하면 MySQL 이 잠그기 전의 옛 목록을 보여 줄 수 있다.
     */
    @Query(value = "select id from users where id = :userId for update", nativeQuery = true)
    Optional<Long> lockUser(Long userId);

    Optional<Application> findByUserIdAndPostingId(Long userId, Long postingId);
}
