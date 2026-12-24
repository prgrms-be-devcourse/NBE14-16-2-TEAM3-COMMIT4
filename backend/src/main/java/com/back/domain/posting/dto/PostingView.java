package com.back.domain.posting.dto;

/** 목록에서 무엇을 볼지. SAVED 와 RECOMMENDED 는 로그인이 필요하다. */
public enum PostingView {
    ALL,
    RECOMMENDED,
    SAVED
}
