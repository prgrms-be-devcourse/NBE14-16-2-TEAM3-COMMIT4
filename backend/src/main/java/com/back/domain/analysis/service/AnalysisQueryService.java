package com.back.domain.analysis.service;

import com.back.domain.analysis.dto.AnalysisResultResponse;
import com.back.domain.analysis.dto.AnalysisSummaryResponse;
import com.back.domain.analysis.entity.TailoredAnalysis;
import com.back.domain.analysis.entity.TailoredAnalysisDocument;
import com.back.domain.analysis.repository.TailoredAnalysisDocumentRepository;
import com.back.domain.analysis.repository.TailoredAnalysisItemRepository;
import com.back.domain.analysis.repository.TailoredAnalysisRepository;
import com.back.domain.application.repository.ApplicationRepository;
import com.back.global.exception.BusinessException;
import com.back.global.exception.ErrorCode;
import com.back.global.response.CursorPageResponse;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Limit;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class AnalysisQueryService {

    private final TailoredAnalysisRepository analysisRepository;
    private final ApplicationRepository applicationRepository;
    private final TailoredAnalysisItemRepository itemRepository;
    private final TailoredAnalysisDocumentRepository documentRepository;

    public CursorPageResponse<AnalysisSummaryResponse> getList(
            Long userId, Long postingId, Long applicationId, Long cursor, int size) {
        // 담기 전에 한 분석도 보여 줘야 해서 지원 id 가 아니라 그 지원의 공고로 거른다.
        Long applicationPostingId = applicationId == null
                ? null
                : applicationRepository
                        .findByIdAndUserId(applicationId, userId)
                        .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND))
                        .getPosting()
                        .getId();
        // 다음 쪽이 있는지 보려고 하나 더 읽는다.
        List<TailoredAnalysis> found =
                analysisRepository.findPage(userId, postingId, applicationPostingId, cursor, Limit.of(size + 1));
        boolean hasNext = found.size() > size;
        List<TailoredAnalysis> page = hasNext ? found.subList(0, size) : found;
        Map<Long, List<TailoredAnalysisDocument>> documents =
                documentRepository
                        .findByAnalysisIdIn(
                                page.stream().map(TailoredAnalysis::getId).toList())
                        .stream()
                        .collect(Collectors.groupingBy(
                                document -> document.getAnalysis().getId()));
        return CursorPageResponse.of(
                page.stream()
                        .map(analysis -> AnalysisSummaryResponse.of(
                                analysis, documents.getOrDefault(analysis.getId(), List.of())))
                        .toList(),
                hasNext ? String.valueOf(page.getLast().getId()) : null);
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
