package com.back.domain.posting.service;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * 공고 가져오기 설정 (app.posting-import).
 *
 * @param dailyLimit 한 사람이 하루에 새로 가져올 수 있는 공고 수
 */
@ConfigurationProperties("app.posting-import")
public record PostingImportProperties(@DefaultValue("30") int dailyLimit) {}
