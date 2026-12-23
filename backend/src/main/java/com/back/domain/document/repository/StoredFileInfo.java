package com.back.domain.document.repository;

/** 파일을 내려줄 때 필요한 정보. */
public record StoredFileInfo(String storageKey, String originalName, String mimeType) {}
