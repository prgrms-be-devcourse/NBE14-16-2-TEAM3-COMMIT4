package com.back.domain.document.support;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;
import org.springframework.jdbc.core.JdbcTemplate;

/** 문서 API 테스트의 준비와 정리. 업로드는 스스로 커밋하므로 @Transactional 대신 직접 지운다. */
public class DocumentFixture {

    public static final long MB = 1024 * 1024;

    private final JdbcTemplate jdbc;
    private final Path folder;
    private final List<Path> filesBefore;
    private final List<Long> userIds = new ArrayList<>();

    public DocumentFixture(JdbcTemplate jdbc, String folder) throws IOException {
        this.jdbc = jdbc;
        this.folder = Path.of(folder);
        this.filesBefore = list();
    }

    /** 사용자 테이블은 다른 담당 것이라 엔티티 없이 SQL 로 넣는다. */
    public Long createUser() {
        String email = UUID.randomUUID() + "@example.com";
        jdbc.update("insert into users (email, nickname) values (?, '문서테스트')", email);
        Long userId = jdbc.queryForObject("select id from users where email = ?", Long.class, email);
        userIds.add(userId);
        return userId;
    }

    /** 실제 파일 없이 용량만 차지하는 행을 넣는다. 파일 하나는 30MB 까지라서 나눠 넣는다. */
    public void useStorage(Long userId, long bytes) {
        for (long left = bytes; left > 0; left -= 30 * MB) {
            jdbc.update(
                    "insert into stored_files (user_id, storage_key, original_name, size_bytes, mime_type, extract_status)"
                            + " values (?, ?, 'filler.pdf', ?, 'application/pdf', 'FAILED')",
                    userId,
                    UUID.randomUUID().toString(),
                    Math.min(left, 30 * MB));
        }
    }

    /** 이 테스트가 만든 사용자의 행만 센다. table 에는 user_id 칸이 있어야 한다. */
    public int count(String table) {
        int count = 0;
        for (Long userId : userIds) {
            count += jdbc.queryForObject("select count(*) from " + table + " where user_id = ?", Integer.class, userId);
        }
        return count;
    }

    /** 이 테스트가 시작된 뒤에 생긴 파일. */
    public List<Path> files() throws IOException {
        return list().stream().filter(file -> !filesBefore.contains(file)).toList();
    }

    /** 이 테스트가 만든 사용자와 그 사용자의 데이터만 지운다. DB 와 폴더는 다른 테스트와 함께 쓴다. */
    public void clean() throws IOException {
        for (Long userId : userIds) {
            // 버전이 가리키는 파일 행은 지울 수 없어서(RESTRICT) 문서부터 지운다
            jdbc.update("delete from documents where user_id = ?", userId);
            jdbc.update("delete from users where id = ?", userId);
        }
        for (Path file : files()) {
            Files.delete(file);
        }
    }

    private List<Path> list() throws IOException {
        try (Stream<Path> files = Files.list(folder)) {
            return files.toList();
        }
    }
}
