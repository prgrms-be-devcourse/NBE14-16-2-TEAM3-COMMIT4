package com.back.domain.document.service;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.stereotype.Component;

/** 올린 파일을 서버의 폴더(app.storage.path)에 저장하고 읽고 지운다. */
@Slf4j
@Component
public class FileStorage {

    private final Path root;

    public FileStorage(@Value("${app.storage.path}") String path) {
        this.root = Path.of(path).toAbsolutePath().normalize();
        try {
            Files.createDirectories(root);
        } catch (IOException e) {
            throw new UncheckedIOException("파일 저장 폴더를 만들 수 없습니다: " + root, e);
        }
    }

    /** 저장하고 파일을 찾을 때 쓸 이름(storageKey)을 돌려준다. 이름은 소문자 UUID 라서 사용자가 보낸 파일 이름과 상관없다. */
    public String save(InputStream content) {
        String storageKey = UUID.randomUUID().toString();
        try {
            Files.copy(content, root.resolve(storageKey));
            return storageKey;
        } catch (IOException e) {
            delete(storageKey); // 쓰다 만 파일을 남기지 않는다
            throw new UncheckedIOException("파일을 저장하지 못했습니다.", e);
        }
    }

    public Resource load(String storageKey) {
        Path file = root.resolve(storageKey);
        if (!Files.isRegularFile(file)) {
            throw new IllegalStateException("저장된 파일이 없습니다. storageKey=" + storageKey);
        }
        return new FileSystemResource(file);
    }

    /**
     * 지우지 못해도 예외를 던지지 않고, 나중에 손으로 지울 수 있게 storageKey 를 로그에 남긴다.
     *
     * @return 이제 파일이 없으면 true(원래 없었어도 true), 지우지 못했으면 false
     */
    public boolean delete(String storageKey) {
        try {
            Files.deleteIfExists(root.resolve(storageKey));
            return true;
        } catch (IOException e) {
            log.error("파일을 지우지 못했습니다. storageKey={}", storageKey, e);
            return false;
        }
    }
}
