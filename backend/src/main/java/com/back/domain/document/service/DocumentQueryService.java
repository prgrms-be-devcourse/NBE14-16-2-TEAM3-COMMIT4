package com.back.domain.document.service;

import com.back.domain.document.dto.StorageResponse;
import com.back.domain.document.repository.StoredFileRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 문서 용량 조회. */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class DocumentQueryService {

    private final StoredFileRepository storedFileRepository;

    public StorageResponse getStorage(Long userId) {
        return new StorageResponse(storedFileRepository.sumSizeBytes(userId), DocumentService.MAX_TOTAL_BYTES);
    }
}
