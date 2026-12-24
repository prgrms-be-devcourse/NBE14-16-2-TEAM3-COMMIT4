package com.back.domain.document.service;

import com.back.domain.document.entity.FileDeletion;
import com.back.domain.document.repository.FileDeletionRepository;
import com.back.domain.document.repository.StoredFileRepository;
import com.back.domain.document.repository.StoredFileRepository.UnusedFile;
import java.util.Collection;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** 문서 버전이나 공고 안 버전을 지운 뒤, 이제 아무도 안 쓰는 파일을 정리한다. */
@Component
@RequiredArgsConstructor
public class StoredFileCleaner {

    private final StoredFileRepository storedFileRepository;
    private final FileDeletionRepository fileDeletionRepository;

    /**
     * 받은 파일 중 이제 아무도 안 쓰는 것만 지운다. 내 문서 버전, 공고 안 버전, 제출본 중 하나라도 쓰면 그대로 둔다.
     *
     * <p>부르는 쪽이 지킬 약속
     *
     * <ol>
     *   <li>같은 트랜잭션 안에서 부른다. 트랜잭션이 없으면 예외가 난다.
     *   <li>그 트랜잭션의 첫 조회로 회원 행을 잠근다(lockUser). 안 잠그면 함께 쓰는 파일을 동시에 지울 때 파일이 영영 남을 수 있다.
     *   <li>파일 id 를 먼저 모으고, 파일을 가리키는 행을 지운 다음 부른다.
     *   <li>실제 파일은 직접 지우지 않는다. 커밋된 뒤 {@link FileDeletionJob} 이 지운다.
     * </ol>
     *
     * <p>예: 지원에서 문서 떼기. 바꾸기도 순서가 같다.
     *
     * <pre>{@code
     * applicationRepository.lockUser(userId);  // 1. 첫 조회. 비었으면 401
     * // 2. 내 지원이고 준비 중인지 확인하고, 그 칸의 공고 안 버전들이 쓰는 파일 id 를 모은다
     * // 3. application_documents 행을 지운다 (공고 안 버전은 DB 가 함께 지운다)
     * storedFileCleaner.deleteUnused(fileIds); // 4. 안 쓰는 파일만 정리
     * }</pre>
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void deleteUnused(Collection<Long> storedFileIds) {
        if (storedFileIds.isEmpty()) {
            return;
        }
        List<UnusedFile> unused = storedFileRepository.findUnused(storedFileIds);
        if (unused.isEmpty()) {
            return;
        }
        fileDeletionRepository.saveAll(unused.stream()
                .map(file -> new FileDeletion(file.getStorageKey()))
                .toList());
        storedFileRepository.deleteAllByIdInBatch(
                unused.stream().map(UnusedFile::getId).toList());
    }
}
