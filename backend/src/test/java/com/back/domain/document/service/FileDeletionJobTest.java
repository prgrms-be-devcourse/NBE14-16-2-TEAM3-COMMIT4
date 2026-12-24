package com.back.domain.document.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.back.domain.document.support.DocumentFixture;
import com.back.support.IntegrationTest;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;

/** 실제 파일 지우기. 테스트에서는 저절로 돌지 않아서 직접 부른다. */
@IntegrationTest
class FileDeletionJobTest {

    @Autowired
    private FileDeletionJob job;

    @Autowired
    private DocumentDeleteService deleteService;

    @Autowired
    private JdbcTemplate jdbc;

    private DocumentFixture fixture;
    private Long userId;
    private Long documentId;
    private Long versionId;
    private Long fileId;
    private String storageKey;

    @BeforeEach
    void setUp(@Value("${app.storage.path}") String folder) throws Exception {
        fixture = new DocumentFixture(jdbc, folder);
        userId = fixture.createUser();
        documentId = fixture.addDocument(userId, "RESUME", "이력서");
        versionId = fixture.addVersion(documentId, 1, null, null);
        fileId = fixture.fileIdOf(versionId);
        storageKey = fixture.storageKeyOf(fileId);
    }

    @AfterEach
    void tearDown() throws Exception {
        fixture.clean();
    }

    @Test
    @DisplayName("정해진 시간마다 도는 작업으로 등록돼 있다. 빠지면 실제 파일이 계속 쌓인다")
    void scheduled() throws Exception {
        assertThat(FileDeletionJob.class.getMethod("run").isAnnotationPresent(Scheduled.class))
                .isTrue();
    }

    @Test
    @DisplayName("지운 버전의 실제 파일과 행만 지운다. 안 지운 버전의 파일은 그대로다")
    void run() throws Exception {
        Path deleted = fixture.writeFile(fileId);
        Path kept = fixture.writeFile(fixture.fileIdOf(fixture.addVersion(documentId, 2, null, null)));

        deleteService.deleteVersion(userId, documentId, versionId);
        assertThat(deleted).exists(); // 요청 안에서는 실제 파일을 지우지 않는다
        job.run();

        assertThat(deleted).doesNotExist();
        assertThat(kept).exists();
        assertThat(fixture.isDeletionRequested(storageKey)).isFalse();
    }

    @Test
    @DisplayName("실제 파일이 이미 없어도 행을 지운다")
    void alreadyGone() {
        deleteService.deleteDocument(userId, documentId);

        job.run();

        assertThat(fixture.isDeletionRequested(storageKey)).isFalse();
    }

    @Test
    @DisplayName("지우지 못하면 행을 남기고 다른 파일은 계속 지운다. 다음 차례에 다시 지운다")
    void retry(@Value("${app.storage.path}") String folder) throws Exception {
        Long otherFile = fixture.fileIdOf(fixture.addVersion(documentId, 2, null, null));
        String otherKey = fixture.storageKeyOf(otherFile);
        fixture.writeFile(otherFile);
        // 비어 있지 않은 폴더는 지울 수 없어서 디스크 오류와 같은 IOException 이 난다
        Path broken = Path.of(folder, storageKey);
        Path child = Files.createDirectories(broken.resolve("child"));
        deleteService.deleteDocument(userId, documentId);

        job.run();
        assertThat(fixture.isDeletionRequested(storageKey)).isTrue();
        assertThat(fixture.isDeletionRequested(otherKey)).isFalse();

        Files.delete(child);
        job.run();
        assertThat(broken).doesNotExist();
        assertThat(fixture.isDeletionRequested(storageKey)).isFalse();
    }
}
