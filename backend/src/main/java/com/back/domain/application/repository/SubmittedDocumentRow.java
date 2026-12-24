package com.back.domain.application.repository;

import com.back.domain.document.entity.DocType;

public record SubmittedDocumentRow(Long historyId, DocType docType, String label, String fileName) {}
