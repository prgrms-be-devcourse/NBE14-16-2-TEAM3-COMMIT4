package com.back.domain.document.repository;

/** 문서마다 센 수. */
public interface DocumentCount {

    Long getDocumentId();

    long getCount();
}
