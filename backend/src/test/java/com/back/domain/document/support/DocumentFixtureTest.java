package com.back.domain.document.support;

import static org.assertj.core.api.Assertions.assertThat;

import com.back.support.IntegrationTest;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;

@IntegrationTest
class DocumentFixtureTest {

    @Autowired
    private JdbcTemplate jdbc;

    @Test
    @DisplayName("정리할 때 다른 테스트가 만든 사용자, 문서, 파일은 세지도 지우지도 않는다")
    void keepsOthersData(@Value("${app.storage.path}") String folder) throws Exception {
        DocumentFixture other = new DocumentFixture(jdbc, folder);
        try {
            Long otherUser = other.createUser();
            jdbc.update("insert into documents (user_id, doc_type, name) values (?, 'ETC', '남의 문서')", otherUser);
            Path otherFile = Files.createFile(Path.of(folder, UUID.randomUUID().toString()));

            DocumentFixture mine = new DocumentFixture(jdbc, folder);
            Long myUser = mine.createUser();
            assertThat(mine.count("documents")).isZero();
            assertThat(mine.files()).isEmpty();
            mine.clean();

            assertThat(other.count("documents")).isEqualTo(1);
            assertThat(otherFile).exists();
            assertThat(jdbc.queryForObject("select count(*) from users where id = ?", Integer.class, myUser))
                    .isZero();
        } finally {
            other.clean();
        }
    }
}
