package com.back.domain.posting.entity;

/** 요건에 연결된 기술을 판정하는 법. ANY 는 하나만 맞아도, ALL 은 모두 맞아야 충족이다. */
public enum MatchMode {
    ANY,
    ALL
}
