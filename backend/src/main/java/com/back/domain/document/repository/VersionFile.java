package com.back.domain.document.repository;

/** 버전과 그 버전이 가리키는 파일의 id. */
public record VersionFile(Long versionId, Long storedFileId) {}
