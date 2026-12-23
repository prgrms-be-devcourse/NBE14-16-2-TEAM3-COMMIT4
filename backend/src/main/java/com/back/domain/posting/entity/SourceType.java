package com.back.domain.posting.entity;

/** 공고가 들어온 길. CRAWLED 는 수집, USER 는 사용자가 주소로 가져온 것, COMPANY 는 회사가 직접 올린 것. */
public enum SourceType {
    CRAWLED,
    USER,
    COMPANY
}
