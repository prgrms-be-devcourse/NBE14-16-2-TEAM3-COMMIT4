package com.back.domain.application.service;

import com.back.domain.application.dto.ApplicationListResponse;
import com.back.domain.application.dto.ApplicationSummaryResponse;
import com.back.domain.application.entity.Application;
import com.back.domain.application.entity.ApplicationStatus;
import com.back.domain.application.repository.ApplicationDocumentRepository;
import com.back.domain.application.repository.ApplicationQueryRepository;
import com.back.domain.application.repository.ApplicationRepository;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class ApplicationQueryService {

    private final ApplicationRepository applicationRepository;
    private final ApplicationQueryRepository applicationQueryRepository;
    private final ApplicationDocumentRepository applicationDocumentRepository;

    public ApplicationListResponse getList(Long userId, ApplicationStatus status, Long cursor, int size) {
        Map<ApplicationStatus, Long> countsByStatus = countByStatus(userId);
        long totalCount = status == null
                ? countsByStatus.values().stream().mapToLong(Long::longValue).sum()
                : countsByStatus.get(status);

        List<Application> rows = applicationQueryRepository.findPage(userId, status, cursor, size + 1);
        boolean hasNext = rows.size() > size;
        List<Application> page = hasNext ? rows.subList(0, size) : rows;
        String nextCursor = hasNext ? page.getLast().getId().toString() : null;
        return new ApplicationListResponse(summarize(page), countsByStatus, nextCursor, hasNext, totalCount);
    }

    public Map<ApplicationStatus, List<ApplicationSummaryResponse>> getBoard(Long userId) {
        Map<ApplicationStatus, List<ApplicationSummaryResponse>> board = new EnumMap<>(ApplicationStatus.class);
        for (ApplicationStatus status : ApplicationStatus.values()) {
            board.put(status, new ArrayList<>());
        }
        for (ApplicationSummaryResponse summary : summarize(applicationRepository.findByUserIdOrderByIdDesc(userId))) {
            board.get(summary.status()).add(summary);
        }
        return board;
    }

    /** 상태별 내 지원 수. 지원이 없는 상태는 0 이다. */
    public Map<ApplicationStatus, Long> countByStatus(Long userId) {
        Map<ApplicationStatus, Long> counts = new EnumMap<>(ApplicationStatus.class);
        for (ApplicationStatus status : ApplicationStatus.values()) {
            counts.put(status, 0L);
        }
        for (ApplicationRepository.StatusCount row : applicationRepository.countByStatus(userId)) {
            counts.put(row.getStatus(), row.getCount());
        }
        return counts;
    }

    private List<ApplicationSummaryResponse> summarize(List<Application> applications) {
        if (applications.isEmpty()) {
            return List.of();
        }
        List<Long> ids = applications.stream().map(Application::getId).toList();
        return ApplicationSummaryResponse.listOf(applications, applicationDocumentRepository.findAttached(ids));
    }
}
