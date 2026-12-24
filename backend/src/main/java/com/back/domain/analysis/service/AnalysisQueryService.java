package com.back.domain.analysis.service;

import com.back.domain.analysis.dto.AnalysisResultResponse;
import com.back.domain.analysis.entity.TailoredAnalysis;
import com.back.domain.analysis.repository.TailoredAnalysisDocumentRepository;
import com.back.domain.analysis.repository.TailoredAnalysisItemRepository;
import com.back.domain.analysis.repository.TailoredAnalysisRepository;
import com.back.global.exception.BusinessException;
import com.back.global.exception.ErrorCode;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class AnalysisQueryService {

    private final TailoredAnalysisRepository analysisRepository;
    private final TailoredAnalysisItemRepository itemRepository;
    private final TailoredAnalysisDocumentRepository documentRepository;

    public AnalysisResultResponse getResult(Long userId, Long analysisId) {
        TailoredAnalysis analysis = analysisRepository
                .findByIdAndUserId(analysisId, userId)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND));
        return AnalysisResultResponse.of(
                analysis,
                itemRepository.findByAnalysisIdOrderById(analysisId),
                documentRepository.findByAnalysisId(analysisId));
    }
}
