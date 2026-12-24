package com.back.domain.application.repository;

import com.back.domain.document.entity.DocType;
import com.back.domain.document.entity.ExtractStatus;

/** 분석에 고를 수 있는 공고 안 버전 하나. */
public record ApplicationVersionChoice(DocType docType, Long versionId, int versionNo, ExtractStatus extractStatus) {}
