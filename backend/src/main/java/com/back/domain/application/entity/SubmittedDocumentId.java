package com.back.domain.application.entity;

import com.back.domain.document.entity.DocType;

public record SubmittedDocumentId(Long statusHistory, DocType docType) {}
