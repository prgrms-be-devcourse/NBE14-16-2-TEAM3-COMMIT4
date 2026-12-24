package com.back.domain.document.repository;

import com.back.domain.document.entity.ExtractStatus;

/** 비교하기 전에 확인할 버전 정보. 본문 대신 글자 수만 있다. 추출에 실패한 버전의 글자 수는 null 이다. */
public record VersionTextInfo(Long id, int versionNo, ExtractStatus extractStatus, Integer textLength) {}
