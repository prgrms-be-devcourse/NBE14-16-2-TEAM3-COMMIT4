package com.back.domain.document.repository;

import com.back.domain.document.entity.StoredFile;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface StoredFileRepository extends JpaRepository<StoredFile, Long> {

    /**
     * 사용자 행을 트랜잭션이 끝날 때까지 잠근다. 같은 사용자의 업로드가 한 번에 하나씩 처리되어 용량 합계와 버전 번호가 어긋나지 않는다.
     *
     * <p>트랜잭션의 첫 조회여야 한다. 다른 조회를 먼저 하면 MySQL 이 잠그기 전의 옛 합계를 보여 줄 수 있다.
     */
    @Query(value = "select id from users where id = :userId for update", nativeQuery = true)
    Optional<Long> lockUser(Long userId);

    /** 사용자가 쓰고 있는 용량(바이트). */
    @Query("select coalesce(sum(f.sizeBytes), 0) from StoredFile f where f.userId = :userId")
    long sumSizeBytes(Long userId);

    // 공고 안 버전과 제출본은 다른 담당의 테이블이라 엔티티 없이 SQL 로 읽기만 한다.

    /** 받은 파일 중 내 문서 버전, 공고 안 버전, 제출본 어디에서도 안 쓰는 것. */
    @Query(value = """
            select f.id as id, f.storage_key as storageKey
            from stored_files f
            where f.id in (:fileIds)
              and not exists (select 1 from document_versions v where v.stored_file_id = f.id)
              and not exists (select 1 from application_document_versions a where a.stored_file_id = f.id)
              and not exists (select 1 from submitted_documents s where s.stored_file_id = f.id)
            """, nativeQuery = true)
    List<UnusedFile> findUnused(Collection<Long> fileIds);

    interface UnusedFile {

        Long getId();

        String getStorageKey();
    }
}
