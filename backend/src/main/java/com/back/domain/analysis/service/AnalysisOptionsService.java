package com.back.domain.analysis.service;

import com.back.domain.analysis.dto.AnalysisOptionsResponse;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional(readOnly = true)
public class AnalysisOptionsService {

    public AnalysisOptionsResponse getOptions(Long userId, Long postingId) {
        return new AnalysisOptionsResponse(
                postingId,
                new AnalysisOptionsResponse.Defaults(null, null, null),
                new AnalysisOptionsResponse.Choices(List.of(), List.of(), List.of()));
    }
}
