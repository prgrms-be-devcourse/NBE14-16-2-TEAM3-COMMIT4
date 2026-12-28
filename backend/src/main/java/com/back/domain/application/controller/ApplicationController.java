package com.back.domain.application.controller;

import com.back.domain.application.dto.ApplicationApplyToBaseResponse;
import com.back.domain.application.dto.ApplicationCreateRequest;
import com.back.domain.application.dto.ApplicationDeletePreviewResponse;
import com.back.domain.application.dto.ApplicationDetailResponse;
import com.back.domain.application.dto.ApplicationDocumentAttachRequest;
import com.back.domain.application.dto.ApplicationDocumentResponse;
import com.back.domain.application.dto.ApplicationListResponse;
import com.back.domain.application.dto.ApplicationStatusUpdateRequest;
import com.back.domain.application.dto.ApplicationSummaryResponse;
import com.back.domain.application.dto.ApplicationUpdateRequest;
import com.back.domain.application.dto.ApplicationVersionUploadRequest;
import com.back.domain.application.dto.ApplicationVersionUploadResponse;
import com.back.domain.application.entity.ApplicationStatus;
import com.back.domain.application.service.ApplicationDeleteService;
import com.back.domain.application.service.ApplicationDetailService;
import com.back.domain.application.service.ApplicationDocumentService;
import com.back.domain.application.service.ApplicationQueryService;
import com.back.domain.application.service.ApplicationService;
import com.back.domain.application.service.ApplicationStatusService;
import com.back.domain.document.controller.FileResponse;
import com.back.domain.document.dto.DocumentUploadRequest;
import com.back.domain.document.dto.DocumentUploadResponse;
import com.back.domain.document.entity.DocType;
import com.back.global.response.ApiResponse;
import com.back.global.security.LoginUser;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.util.List;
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
public class ApplicationController {

    private final ApplicationService applicationService;
    private final ApplicationQueryService applicationQueryService;
    private final ApplicationDetailService applicationDetailService;
    private final ApplicationDocumentService applicationDocumentService;
    private final ApplicationStatusService applicationStatusService;
    private final ApplicationDeleteService applicationDeleteService;

    @GetMapping("/applications")
    public ApiResponse<ApplicationListResponse> list(
            @AuthenticationPrincipal LoginUser loginUser,
            @RequestParam(required = false) ApplicationStatus status,
            @RequestParam(required = false) Long cursor,
            @RequestParam(defaultValue = "20") @Min(1) @Max(50) int size) {
        return ApiResponse.ok(applicationQueryService.getList(loginUser.id(), status, cursor, size));
    }

    @GetMapping("/applications/board")
    public ApiResponse<Map<ApplicationStatus, List<ApplicationSummaryResponse>>> board(
            @AuthenticationPrincipal LoginUser loginUser) {
        return ApiResponse.ok(applicationQueryService.getBoard(loginUser.id()));
    }

    @GetMapping("/applications/{applicationId}")
    public ApiResponse<ApplicationDetailResponse> detail(
            @AuthenticationPrincipal LoginUser loginUser, @PathVariable Long applicationId) {
        return ApiResponse.ok(applicationDetailService.getDetail(loginUser.id(), applicationId));
    }

    @PatchMapping("/applications/{applicationId}")
    public ApiResponse<ApplicationSummaryResponse> update(
            @AuthenticationPrincipal LoginUser loginUser,
            @PathVariable Long applicationId,
            @Valid @RequestBody ApplicationUpdateRequest request) {
        return ApiResponse.ok(
                applicationService.changeDeadlineAlert(loginUser.id(), applicationId, request.deadlineAlertOn()));
    }

    @GetMapping("/applications/{applicationId}/delete-preview")
    public ApiResponse<ApplicationDeletePreviewResponse> deletePreview(
            @AuthenticationPrincipal LoginUser loginUser, @PathVariable Long applicationId) {
        return ApiResponse.ok(applicationDeleteService.preview(loginUser.id(), applicationId));
    }

    @DeleteMapping("/applications/{applicationId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@AuthenticationPrincipal LoginUser loginUser, @PathVariable Long applicationId) {
        applicationDeleteService.delete(loginUser.id(), applicationId);
    }

    @PatchMapping("/applications/{applicationId}/status")
    public ApiResponse<ApplicationDetailResponse> changeStatus(
            @AuthenticationPrincipal LoginUser loginUser,
            @PathVariable Long applicationId,
            @Valid @RequestBody ApplicationStatusUpdateRequest request) {
        return ApiResponse.ok(applicationStatusService.changeStatus(
                loginUser.id(), applicationId, request.status(), Boolean.TRUE.equals(request.confirmNoDocuments())));
    }

    @PostMapping("/applications")
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<ApplicationSummaryResponse> save(
            @AuthenticationPrincipal LoginUser loginUser, @Valid @RequestBody ApplicationCreateRequest request) {
        return ApiResponse.ok(applicationService.save(loginUser.id(), request.postingId()));
    }

    @PutMapping("/applications/{applicationId}/documents/{docType}")
    public ApiResponse<ApplicationDocumentResponse> attachDocument(
            @AuthenticationPrincipal LoginUser loginUser,
            @PathVariable Long applicationId,
            @PathVariable DocType docType,
            @Valid @RequestBody ApplicationDocumentAttachRequest request) {
        return ApiResponse.ok(
                applicationDocumentService.attach(loginUser.id(), applicationId, docType, request.documentVersionId()));
    }

    @DeleteMapping("/applications/{applicationId}/documents/{docType}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void detachDocument(
            @AuthenticationPrincipal LoginUser loginUser,
            @PathVariable Long applicationId,
            @PathVariable DocType docType) {
        applicationDocumentService.detach(loginUser.id(), applicationId, docType);
    }

    @PostMapping(
            path = "/applications/{applicationId}/documents/{docType}/versions",
            consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<ApplicationVersionUploadResponse> uploadVersion(
            @AuthenticationPrincipal LoginUser loginUser,
            @PathVariable Long applicationId,
            @PathVariable DocType docType,
            @Valid @ModelAttribute ApplicationVersionUploadRequest request) {
        return ApiResponse.ok(
                applicationDocumentService.uploadVersion(loginUser.id(), applicationId, docType, request.file()));
    }

    @PostMapping(
            path = "/applications/{applicationId}/documents/{docType}/files",
            consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<DocumentUploadResponse> uploadAndAttach(
            @AuthenticationPrincipal LoginUser loginUser,
            @PathVariable Long applicationId,
            @PathVariable DocType docType,
            @Valid @ModelAttribute DocumentUploadRequest request) {
        return ApiResponse.ok(
                applicationDocumentService.uploadAndAttach(loginUser.id(), applicationId, docType, request));
    }

    @PostMapping("/application-document-versions/{versionId}/apply-to-base")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public ApiResponse<ApplicationApplyToBaseResponse> applyToBase(
            @AuthenticationPrincipal LoginUser loginUser, @PathVariable Long versionId) {
        return ApiResponse.ok(applicationDocumentService.applyToBase(loginUser.id(), versionId));
    }

    @GetMapping("/application-document-versions/{versionId}/file")
    public ResponseEntity<Resource> download(
            @AuthenticationPrincipal LoginUser loginUser, @PathVariable Long versionId) {
        return FileResponse.of(applicationDocumentService.download(loginUser.id(), versionId));
    }
}
