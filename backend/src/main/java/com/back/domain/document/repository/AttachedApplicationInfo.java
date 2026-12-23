package com.back.domain.document.repository;

/** 내 문서의 버전 하나를 붙인 지원. */
public interface AttachedApplicationInfo {

    Long getApplicationId();

    Long getPostingId();

    String getCompanyName();

    String getPostingTitle();

    String getStatus();

    Long getVersionId();

    int getVersionNo();
}
