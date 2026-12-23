package com.back.domain.document.entity;

/** 문서 종류. 베이스 문서는 ETC 를 뺀 세 종류만 가질 수 있다. */
public enum DocType {
    RESUME,
    PORTFOLIO,
    COVER_LETTER,
    ETC
}
