package com.back.domain.analysis.service;

import com.back.domain.analysis.dto.AnalysisResultResponse;
import com.back.domain.analysis.dto.AnalysisSummaryResponse;
import com.back.domain.analysis.entity.TailoredAnalysis;
import com.back.domain.analysis.entity.TailoredAnalysisDocument;
import com.back.domain.analysis.repository.TailoredAnalysisDocumentRepository;
import com.back.domain.analysis.repository.TailoredAnalysisItemRepository;
import com.back.domain.analysis.repository.TailoredAnalysisRepository;
import com.back.global.exception.BusinessException;
import com.back.global.exception.ErrorCode;
import com.back.global.response.CursorPageResponse;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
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

    public CursorPageResponse<AnalysisSummaryResponse> getList(Long userId) {
        List<TailoredAnalysis> page = analysisRepository.findByUserIdOrderByIdDesc(userId);
        Map<Long, List<TailoredAnalysisDocument>> documents =
                documentRepository
                        .findByAnalysisIdIn(
                                page.stream().map(TailoredAnalysis::getId).toList())
                        .stream()
                        .collect(Collectors.groupingBy(
                                document -> document.getAnalysis().getId()));
        return CursorPageResponse.last(page.stream()
                .map(analysis ->
                        AnalysisSummaryResponse.of(analysis, documents.getOrDefault(analysis.getId(), List.of())))
                .toList());
    }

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
