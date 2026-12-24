package com.back.domain.document.controller;

import com.back.domain.document.dto.BaseDocumentRequest;
import com.back.domain.document.dto.BaseDocumentResponse;
import com.back.domain.document.dto.CompareMode;
import com.back.domain.document.dto.DocumentDeleteResponse;
import com.back.domain.document.dto.DocumentDetailResponse;
import com.back.domain.document.dto.DocumentListResponse;
import com.back.domain.document.dto.DocumentRenameRequest;
import com.back.domain.document.dto.DocumentUploadRequest;
import com.back.domain.document.dto.DocumentUploadResponse;
import com.back.domain.document.dto.StorageResponse;
import com.back.domain.document.dto.VersionCompareResponse;
import com.back.domain.document.dto.VersionUploadRequest;
import com.back.domain.document.dto.VersionUploadResponse;
import com.back.domain.document.entity.DocType;
import com.back.domain.document.service.BaseDocumentService;
import com.back.domain.document.service.DocumentCompareService;
import com.back.domain.document.service.DocumentDeleteService;
import com.back.domain.document.service.DocumentQueryService;
import com.back.domain.document.service.DocumentService;
import com.back.global.response.ApiResponse;
import com.back.global.security.LoginUser;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.core.io.Resource;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1")
@RequiredArgsConstructor
public class DocumentController {

    private final DocumentService documentService;
    private final DocumentQueryService documentQueryService;
    private final DocumentDeleteService documentDeleteService;
    private final BaseDocumentService baseDocumentService;
    private final DocumentCompareService documentCompareService;

    @GetMapping("/documents")
    public ApiResponse<DocumentListResponse> list(
            @AuthenticationPrincipal LoginUser loginUser,
            @RequestParam(required = false) DocType docType,
            @RequestParam(required = false) @Size(max = 100) String query,
            @RequestParam(required = false) Long cursor,
            @RequestParam(defaultValue = "20") @Min(1) @Max(50) int size) {
        return ApiResponse.ok(documentQueryService.getList(loginUser.id(), docType, query, cursor, size));
    }

    @GetMapping("/documents/storage")
    public ApiResponse<StorageResponse> storage(@AuthenticationPrincipal LoginUser loginUser) {
        return ApiResponse.ok(documentQueryService.getStorage(loginUser.id()));
    }

    @GetMapping("/documents/{documentId}")
    public ApiResponse<DocumentDetailResponse> detail(
            @AuthenticationPrincipal LoginUser loginUser, @PathVariable Long documentId) {
        return ApiResponse.ok(documentQueryService.getDetail(loginUser.id(), documentId));
    }

    @PostMapping(path = "/documents", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<DocumentUploadResponse> upload(
            @AuthenticationPrincipal LoginUser loginUser,
            @RequestParam DocType docType,
            @Valid @ModelAttribute DocumentUploadRequest request) {
        return ApiResponse.ok(documentService.upload(loginUser.id(), docType, request));
    }

    @PostMapping(path = "/documents/{documentId}/versions", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<VersionUploadResponse> uploadVersion(
            @AuthenticationPrincipal LoginUser loginUser,
            @PathVariable Long documentId,
            @Valid @ModelAttribute VersionUploadRequest request) {
        return ApiResponse.ok(documentService.uploadVersion(loginUser.id(), documentId, request));
    }

    @PatchMapping("/documents/{documentId}")
    public ApiResponse<DocumentDetailResponse> rename(
            @AuthenticationPrincipal LoginUser loginUser,
            @PathVariable Long documentId,
            @Valid @RequestBody DocumentRenameRequest request) {
        documentService.rename(loginUser.id(), documentId, request.name());
        return ApiResponse.ok(documentQueryService.getDetail(loginUser.id(), documentId));
    }

    @DeleteMapping("/documents/{documentId}")
    public ApiResponse<DocumentDeleteResponse> delete(
            @AuthenticationPrincipal LoginUser loginUser, @PathVariable Long documentId) {
        return ApiResponse.ok(documentDeleteService.deleteDocument(loginUser.id(), documentId));
    }

    @DeleteMapping("/documents/{documentId}/versions/{versionId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteVersion(
            @AuthenticationPrincipal LoginUser loginUser, @PathVariable Long documentId, @PathVariable Long versionId) {
        documentDeleteService.deleteVersion(loginUser.id(), documentId, versionId);
    }

    @GetMapping("/documents/{documentId}/compare")
    public ApiResponse<VersionCompareResponse> compare(
            @AuthenticationPrincipal LoginUser loginUser,
            @PathVariable Long documentId,
            @RequestParam Long from,
            @RequestParam Long to,
            @RequestParam(defaultValue = "CHANGES") CompareMode mode) {
        return ApiResponse.ok(documentCompareService.compare(loginUser.id(), documentId, from, to, mode));
    }

    @GetMapping("/base-documents")
    public ApiResponse<Map<DocType, BaseDocumentResponse>> baseDocuments(@AuthenticationPrincipal LoginUser loginUser) {
        return ApiResponse.ok(baseDocumentService.getAll(loginUser.id()));
    }

    @PutMapping("/base-documents/{docType}")
    public ApiResponse<Map<DocType, BaseDocumentResponse>> setBaseDocument(
            @AuthenticationPrincipal LoginUser loginUser,
            @PathVariable DocType docType,
            @Valid @RequestBody BaseDocumentRequest request) {
        return ApiResponse.ok(baseDocumentService.set(loginUser.id(), docType, request.documentVersionId()));
    }

    @GetMapping("/document-versions/{versionId}/file")
    public ResponseEntity<Resource> download(
            @AuthenticationPrincipal LoginUser loginUser, @PathVariable Long versionId) {
        return FileResponse.of(documentService.download(loginUser.id(), versionId));
    }
}
