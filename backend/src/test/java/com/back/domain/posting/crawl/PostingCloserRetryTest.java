package com.back.domain.posting.crawl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;

import com.back.support.IntegrationTest;
import com.back.support.RecommendationFixture;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** 재시도가 실패한 트랜잭션을 이어 쓰지 않는지 본다. 커밋을 직접 지켜보므로 테스트를 트랜잭션으로 감싸지 않는다. */
@IntegrationTest
class PostingCloserRetryTest {

    @Autowired
    private PostingCloser closer;

    @Autowired
    private JdbcTemplate jdbc;

    @MockitoSpyBean
    private PlatformTransactionManager transactionManager;

    private RecommendationFixture fixture;

    @AfterEach
    void cleanUp() {
        fixture.cleanUp();
    }

    @Test
    @DisplayName("첫 시도가 롤백되면 새 트랜잭션에서 다시 닫는다")
    void retriesInNewTransaction() {
        fixture = new RecommendationFixture(jdbc);
        long postingId = fixture.posting();
        jdbc.update("update job_postings set deadline = '2020-01-01' where id = ?", postingId);
        List<String> ends = new ArrayList<>();
        doAnswer(invocation -> {
                    String name = TransactionSynchronizationManager.getCurrentTransactionName();
                    // 뒤에서 도는 다른 트랜잭션은 건드리지 않는다
                    if (name == null || !name.endsWith(".closeExpired")) {
                        return invocation.callRealMethod();
                    }
                    if (ends.isEmpty()) {
                        transactionManager.rollback(invocation.<TransactionStatus>getArgument(0));
                        ends.add("rollback");
                        throw new CannotAcquireLockException("교착");
                    }
                    invocation.callRealMethod();
                    ends.add("commit");
                    return null;
                })
                .when(transactionManager)
                .commit(any());

        closer.closeExpired();

        assertThat(ends).containsExactly("rollback", "commit");
        assertThat(jdbc.queryForObject("select status from job_postings where id = ?", String.class, postingId))
                .isEqualTo("CLOSED");
    }
}
