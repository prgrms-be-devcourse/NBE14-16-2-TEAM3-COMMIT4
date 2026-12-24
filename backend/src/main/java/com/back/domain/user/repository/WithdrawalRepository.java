package com.back.domain.user.repository;

import lombok.RequiredArgsConstructor;
import org.springframework.dao.support.DataAccessUtils;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * 탈퇴하는 회원의 데이터를 지운다. 다른 담당의 테이블(지원, 문서, 파일)도 함께 지우므로 엔티티 없이 SQL 로 한다.
 *
 * <p>나머지 테이블은 {@code users} 를 지울 때 DB 가 함께 지운다(ON DELETE CASCADE). 회원에 딸린 테이블을 새로 만들 때도 CASCADE 로
 * 두면 여기를 고치지 않아도 된다.
 */
@Repository
@RequiredArgsConstructor
public class WithdrawalRepository {

    private final JdbcTemplate jdbc;

    /**
     * 회원 행을 트랜잭션이 끝날 때까지 잠근다. 업로드와 담기도 같은 행을 잠그므로, 탈퇴 도중에 새 파일이 들어와 지울 목록에서 빠지지 않는다.
     *
     * @return 이미 탈퇴해서 회원이 없으면 false
     */
    public boolean lockUser(long userId) {
        return DataAccessUtils.singleResult(
                        jdbc.queryForList("select id from users where id = ? for update", Long.class, userId))
                != null;
    }

    /**
     * 회원의 데이터를 모두 지운다. {@link #lockUser} 와 같은 트랜잭션에서 부른다.
     *
     * <p>순서를 바꾸면 안 된다. 지원에 붙인 버전과, 버전·제출본이 쓰는 파일은 가리키는 행이 남아 있으면 지울 수 없다(RESTRICT). {@code users} 만 지워도
     * 지금은 DB 가 맞는 순서로 함께 지우지만, 정해진 순서가 아니라서 기대지 않는다. AI 호출 기록은 DB 가 회원 ID 를 비워 누구의 것인지 모르게 남긴다.
     */
    public void deleteAll(long userId) {
        // stored_files 가 지워지면 어떤 실제 파일을 지울지 알 수 없어서 먼저 적어 둔다. 실제 파일은 커밋된 뒤 문서 쪽의 정리 작업이 지운다.
        jdbc.update(
                "insert into file_deletions (storage_key) select storage_key from stored_files where user_id = ?",
                userId);
        jdbc.update("delete from applications where user_id = ?", userId);
        jdbc.update("delete from documents where user_id = ?", userId);
        jdbc.update("delete from users where id = ?", userId);
    }
}
