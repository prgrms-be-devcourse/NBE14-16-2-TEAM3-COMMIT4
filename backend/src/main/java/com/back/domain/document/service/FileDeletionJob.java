package com.back.domain.document.service;

import com.back.domain.document.entity.FileDeletion;
import com.back.domain.document.repository.FileDeletionRepository;
import java.util.List;
import java.util.concurrent.TimeUnit;
import lombok.RequiredArgsConstructor;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** file_deletions 에 적힌 실제 파일을 1분마다 지운다. 실패한 것은 행을 남겨 두고 다음 차례에 다시 한다. */
@Component
@RequiredArgsConstructor
public class FileDeletionJob {

    private final FileDeletionRepository fileDeletionRepository;
    private final FileStorage fileStorage;

    // @Transactional 을 붙이지 않는다. 파일을 지우는 동안 DB 연결을 붙잡지 않기 위해서다.
    @Scheduled(fixedDelay = 1, timeUnit = TimeUnit.MINUTES)
    public void run() {
        for (FileDeletion deletion : fileDeletionRepository.findAll()) {
            if (fileStorage.delete(deletion.getStorageKey())) {
                // 다른 서버가 먼저 지운 행이어도 예외가 나지 않는 삭제를 쓴다
                fileDeletionRepository.deleteAllByIdInBatch(List.of(deletion.getId()));
            }
        }
    }
}
