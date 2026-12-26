package com.back.domain.document.service;

import com.back.domain.document.entity.ReviewStatus;
import com.back.domain.document.repository.NormalizedDocumentRepository;
import com.back.domain.document.repository.ReviewLockRepository;
import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Component;

/** 검토가 진행 중인지, 실패했는지 본다 (명세 0-5). */
@Slf4j
@Component
@RequiredArgsConstructor
public class ReviewStatusReader {

    private final ReviewLockRepository reviewLockRepository;
    private final NormalizedDocumentRepository normalizedDocumentRepository;

    /**
     * 버전마다 진행 중이면 PROCESSING, 마지막 AI 검토가 실패했으면 FAILED. 둘 다 아닌 버전은 나오지 않는다. 그런 버전은 저장된 결과가 있으면 DONE
     * 이고, 없으면 검토한 적이 없는 것이다.
     *
     * <p>저장된 결과보다 먼저 읽어야 한다. 잠금은 결과를 커밋한 뒤에 풀리므로, 결과를 먼저 읽으면 그 사이 끝난 검토가 "검토한 적 없음"으로
     * 보인다. 부르는 트랜잭션이 이미 다른 조회를 했다면 READ_COMMITTED 여야 새 결과가 보인다.
     */
    public Map<Long, ReviewStatus> find(Collection<Long> versionIds) {
        Map<Long, ReviewStatus> statuses = new HashMap<>();
        if (versionIds.isEmpty()) {
            return statuses;
        }
        Set<Long> inProgress = findInProgress(versionIds);
        normalizedDocumentRepository
                .findFailedVersionIds(versionIds)
                .forEach(versionId -> statuses.put(versionId, ReviewStatus.FAILED));
        inProgress.forEach(versionId -> statuses.put(versionId, ReviewStatus.PROCESSING));
        return statuses;
    }

    /** Redis 가 끊겨도 문서와 결과는 볼 수 있어야 해서, 그때는 진행 중인 검토가 없는 것으로 본다. */
    private Set<Long> findInProgress(Collection<Long> versionIds) {
        try {
            return reviewLockRepository.findInProgress(versionIds);
        } catch (DataAccessException e) {
            log.warn("진행 중인 검토를 읽지 못함: {}", e.getClass().getName());
            return Set.of();
        }
    }
}
