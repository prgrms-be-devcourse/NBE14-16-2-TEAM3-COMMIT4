package com.back.domain.document.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.SequenceInputStream;
import java.io.UncheckedIOException;
import java.nio.file.Path;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class FileStorageTest {

    @TempDir
    private Path folder;

    private FileStorage storage;

    @BeforeEach
    void setUp() {
        storage = new FileStorage(folder.resolve("files").toString());
    }

    @Test
    @DisplayName("저장한 바이트를 그대로 읽는다. 이름은 소문자 UUID 다")
    void saveAndLoad() throws Exception {
        byte[] content = {0, 1, 2, (byte) 0xff};

        String key = storage.save(new ByteArrayInputStream(content));

        assertThat(key).matches("[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}");
        assertThat(storage.load(key).getContentAsByteArray()).isEqualTo(content);
    }

    @Test
    @DisplayName("지운 파일은 읽을 수 없고, 없는 파일을 지워도 예외가 나지 않는다")
    void delete() {
        String key = storage.save(new ByteArrayInputStream(new byte[] {1}));

        storage.delete(key);
        storage.delete(key);

        assertThatThrownBy(() -> storage.load(key))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining(key);
    }

    @Test
    @DisplayName("저장하다 실패하면 쓰다 만 파일을 남기지 않는다")
    void saveFailure() throws IOException {
        InputStream closed = InputStream.nullInputStream();
        closed.close();
        InputStream broken = new SequenceInputStream(new ByteArrayInputStream(new byte[] {1}), closed);

        assertThatThrownBy(() -> storage.save(broken)).isInstanceOf(UncheckedIOException.class);
        assertThat(folder.resolve("files")).isEmptyDirectory();
    }
}
