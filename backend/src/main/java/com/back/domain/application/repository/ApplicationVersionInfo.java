package com.back.domain.application.repository;

import java.time.LocalDateTime;

public record ApplicationVersionInfo(Long id, int versionNo, String fileName, LocalDateTime createdAt) {}
