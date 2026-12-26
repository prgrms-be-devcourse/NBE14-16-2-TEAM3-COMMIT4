package com.back.domain.document.repository;

import com.back.domain.document.entity.DocType;
import com.back.domain.document.entity.ExtractStatus;

/** 고를 수 있는 내 문서의 버전 하나. 추출한 글은 읽지 않는다. */
public record VersionChoice(
        DocType docType, String documentName, Long versionId, int versionNo, ExtractStatus extractStatus) {}
