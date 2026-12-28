package com.back.domain.document.service;

import com.back.domain.document.dto.DocumentUploadRequest;
import com.back.domain.document.dto.DocumentUploadResponse;
import com.back.domain.document.dto.VersionUploadRequest;
import com.back.domain.document.dto.VersionUploadResponse;
import com.back.domain.document.entity.DocType;
import com.back.domain.document.entity.Document;
import com.back.domain.document.entity.DocumentVersion;
import com.back.domain.document.entity.StoredFile;
import com.back.domain.document.repository.DocumentRepository;
import com.back.domain.document.repository.DocumentVersionRepository;
import com.back.domain.document.repository.StoredFileInfo;
import com.back.domain.document.repository.StoredFileRepository;
import com.back.global.exception.BusinessException;
import com.back.global.exception.ErrorCode;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.text.Normalizer;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import java.util.function.Function;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.io.Resource;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.multipart.MultipartFile;

/** 문서와 새 버전 올리기, 문서 이름 바꾸기, 버전 파일 받기. */
@Slf4j
@Service
@RequiredArgsConstructor
public class DocumentService {

    static final long MAX_FILE_BYTES = 30L * 1024 * 1024;
    static final long MAX_TOTAL_BYTES = 200L * 1024 * 1024;
    private static final int MAX_FILE_NAME_LENGTH = 255;

    private final DocumentRepository documentRepository;
    private final DocumentVersionRepository documentVersionRepository;
    private final StoredFileRepository storedFileRepository;
    private final FileStorage fileStorage;
    private final DocumentFileParser documentFileParser;
    private final TransactionTemplate transactionTemplate;
    private final DocumentAiReviewService documentAiReviewService;

    public DocumentUploadResponse upload(Long userId, DocType docType, DocumentUploadRequest request) {
        return upload(userId, docType, request, version -> {});
    }

    /** 문서를 저장한 트랜잭션 안에서 {@code afterSave} 까지 실행한다. 여기서 실패하면 문서와 파일도 남지 않는다. 그 종류의 첫 문서면 AI 검토를 자동으로 시작한다. */
    public DocumentUploadResponse upload(
            Long userId, DocType docType, DocumentUploadRequest request, Consumer<DocumentVersion> afterSave) {
        DocumentUploadResponse uploaded = storeFile(userId, request.file(), storedFile -> {
            boolean autoBase = docType != DocType.ETC && !documentRepository.existsByUserIdAndDocType(userId, docType);
            Document document = new Document(userId, docType, request.name());
            int versionNo = document.nextVersionNo();
            documentRepository.save(document);
            DocumentVersion version = documentVersionRepository.save(
                    new DocumentVersion(document, versionNo, storedFile, request.memo()));
            afterSave.accept(version);
            return new DocumentUploadResponse(document.getId(), VersionUploadResponse.from(version), autoBase, null);
        });
        // 문서를 커밋한 뒤에 시작한다. 시작하지 못해도 올리기는 성공이다
        if (!uploaded.autoBase() || uploaded.version().extractFailed()) {
            return uploaded;
        }
        return uploaded.withReviewStatus(documentAiReviewService
                .startIfPossible(userId, uploaded.version().id())
                .status());
    }

    public VersionUploadResponse uploadVersion(Long userId, Long documentId, VersionUploadRequest request) {
        return storeFile(userId, request.file(), storedFile -> {
            Document document = documentRepository
                    .findByIdAndUserId(documentId, userId)
                    .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND));
            DocumentVersion version = documentVersionRepository.save(
                    new DocumentVersion(document, document.nextVersionNo(), storedFile, request.memo()));
            return VersionUploadResponse.from(version);
        });
    }

    @Transactional
    public void rename(Long userId, Long documentId, String name) {
        // 업로드는 문서의 모든 칸을 저장한다. 안 잠그면 그 사이 바꾼 이름을 옛 이름으로 덮어쓴다
        if (storedFileRepository.lockUser(userId).isEmpty()) {
            throw new BusinessException(ErrorCode.LOGIN_REQUIRED); // 로그인한 뒤 탈퇴한 사용자
        }
        if (documentRepository.rename(documentId, userId, name) == 0) {
            throw new BusinessException(ErrorCode.NOT_FOUND);
        }
    }

    public DownloadFile download(Long userId, Long versionId) {
        StoredFileInfo info = documentVersionRepository
                .findFileInfo(versionId, userId)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND));
        return open(info);
    }

    public DownloadFile open(StoredFileInfo info) {
        return new DownloadFile(fileStorage.load(info.storageKey()), info.originalName(), info.mimeType());
    }

    /**
     * 파일을 검사하고 저장한 뒤, 한 트랜잭션 안에서 stored_files 행과 {@code saveRows} 의 행들을 저장한다.
     *
     * <p>오래 걸리는 글자 추출과 파일 저장은 DB 연결을 붙잡지 않게 트랜잭션 밖에서 한다. 실제 파일을 먼저 저장하고 DB 가 실패하면
     * 지운다. 순서가 반대면 DB 에는 있는데 파일이 없는 문서가 생길 수 있다.
     *
     * <p>커밋을 시작한 뒤에 난 오류는 DB 에 저장됐는지 알 수 없어서 파일을 남긴다. 스프링의 afterCompletion 은 쓰지 않는다. 커밋
     * 응답이 끊겨도 롤백(STATUS_ROLLED_BACK)이라고 알려 주기 때문이다.
     *
     * <p>다른 트랜잭션 안에서 부르지 않는다. 바깥 커밋이 실패하면 저장한 파일을 지우지 못한다.
     */
    public <T> T storeFile(Long userId, MultipartFile file, Function<StoredFile, T> saveRows) {
        String fileName = checkFileName(file);
        checkFileSize(file);

        String mimeType;
        Optional<String> text;
        String storageKey;
        try {
            try (InputStream content = file.getInputStream()) {
                mimeType = documentFileParser.detectMimeType(fileName, content);
            }
            // 이미 한도를 넘은 사람은 오래 걸리는 추출 전에 거절한다. 동시에 올릴 수 있으니 잠근 뒤에 한 번 더 본다.
            checkStorageLimit(userId, file);
            text = documentFileParser.extractText(mimeType, file);
            try (InputStream content = file.getInputStream()) {
                storageKey = fileStorage.save(content);
            }
        } catch (IOException e) {
            throw new UncheckedIOException("올린 파일을 읽지 못했습니다.", e);
        }

        AtomicBoolean commitStarted = new AtomicBoolean();
        try {
            return transactionTemplate.execute(status -> {
                // 잠금이 트랜잭션의 첫 조회여야 한다 (lockUser 설명 참고)
                if (storedFileRepository.lockUser(userId).isEmpty()) {
                    throw new BusinessException(ErrorCode.LOGIN_REQUIRED); // 로그인한 뒤 탈퇴한 사용자
                }
                checkStorageLimit(userId, file);
                StoredFile storedFile = storedFileRepository.save(text.map(extracted ->
                                StoredFile.extracted(userId, storageKey, fileName, file.getSize(), mimeType, extracted))
                        .orElseGet(() ->
                                StoredFile.extractFailed(userId, storageKey, fileName, file.getSize(), mimeType)));
                T response = saveRows.apply(storedFile);
                // 남은 SQL 을 여기서 모두 보내야 제약 위반 같은 확실한 실패가 커밋 전에 드러난다
                storedFileRepository.flush();
                commitStarted.set(true);
                return response;
            });
        } catch (RuntimeException | Error e) {
            if (commitStarted.get()) {
                log.error(
                        "커밋 결과를 알 수 없어 파일을 남깁니다. storageKey={}, 원인={}",
                        storageKey,
                        e.getClass().getName());
            } else {
                fileStorage.delete(storageKey);
            }
            throw e;
        }
    }

    private void checkStorageLimit(Long userId, MultipartFile file) {
        long usedBytes = storedFileRepository.sumSizeBytes(userId);
        if (usedBytes + file.getSize() > MAX_TOTAL_BYTES) {
            throw new BusinessException(
                    ErrorCode.STORAGE_LIMIT_EXCEEDED, Map.of("usedBytes", usedBytes, "limitBytes", MAX_TOTAL_BYTES));
        }
    }

    private static String checkFileName(MultipartFile file) {
        String original = file.getOriginalFilename() == null ? "" : file.getOriginalFilename();
        // 맥은 한글을 자모로 풀어서(NFD) 보낸다. 합쳐 두지 않으면 윈도우에서 "ㅇㅣㄹㅕㄱㅅㅓ" 처럼 보인다.
        String fileName = Normalizer.normalize(original, Normalizer.Form.NFC)
                .replaceAll("\\p{Cc}", "") // 줄바꿈 같은 제어 문자
                .replaceAll("(?s).*[/\\\\]", ""); // 앞에 붙은 폴더 경로
        if (fileName.length() > MAX_FILE_NAME_LENGTH) {
            throw new BusinessException(ErrorCode.INVALID_INPUT, "파일 이름은 255자까지 쓸 수 있어요.");
        }
        return fileName;
    }

    private static void checkFileSize(MultipartFile file) {
        if (file.isEmpty()) {
            throw new BusinessException(ErrorCode.INVALID_INPUT, "빈 파일은 올릴 수 없어요.");
        }
        if (file.getSize() > MAX_FILE_BYTES) {
            throw new BusinessException(ErrorCode.FILE_TOO_LARGE);
        }
    }

    public record DownloadFile(Resource content, String fileName, String mimeType) {}
}
