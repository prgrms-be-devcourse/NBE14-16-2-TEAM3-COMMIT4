package com.back.domain.application.repository;

import com.back.domain.application.entity.Application;
import java.util.Optional;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface ApplicationRepository extends JpaRepository<Application, Long> {

    /** 트랜잭션의 첫 조회여야 한다. 다른 조회를 먼저 하면 MySQL 이 잠그기 전의 옛 목록을 보여 줄 수 있다. */
    @Query(value = "select id from users where id = :userId for update", nativeQuery = true)
    Optional<Long> lockUser(Long userId);

    @EntityGraph(attributePaths = "posting.company")
    Optional<Application> findByUserIdAndPostingId(Long userId, Long postingId);
}
