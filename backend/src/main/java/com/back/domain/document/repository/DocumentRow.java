package com.back.domain.document.repository;

import com.back.domain.document.entity.DocType;

/** 목록의 문서 하나와 최신 버전. */
public record DocumentRow(Long id, DocType docType, String name, VersionInfo latestVersion) {}
