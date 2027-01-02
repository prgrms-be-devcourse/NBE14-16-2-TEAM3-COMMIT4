package com.back.domain.document.controller;

import com.back.domain.document.dto.AiReviewRequest;
import com.back.domain.document.dto.DocumentReviewResponse;
import com.back.domain.document.dto.ManualReviewRequest;
import com.back.domain.document.dto.ResumeImportRequest;
import com.back.domain.document.dto.ReviewConfirmRequest;
import com.back.domain.document.dto.ReviewConfirmResponse;
import com.back.domain.document.dto.ReviewStartRequest;
import com.back.domain.document.dto.ReviewStartResponse;
import com.back.domain.document.dto.ReviewUpdateRequest;
import com.back.domain.document.entity.ReviewStatus;
import com.back.domain.document.service.DocumentAiReviewService;
import com.back.domain.document.service.DocumentReviewService;
import com.back.global.response.ApiResponse;
import com.back.global.security.LoginUser;
import jakarta.validation.Valid;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1")
@RequiredArgsConstructor
public class DocumentReviewController {

    private final DocumentReviewService documentReviewService;
    private final DocumentAiReviewService documentAiReviewService;

    @PostMapping("/document-versions/{versionId}/reviews")
    public ResponseEntity<ApiResponse<?>> start(
            @AuthenticationPrincipal LoginUser loginUser,
            @PathVariable Long versionId,
            @Valid @RequestBody ReviewStartRequest request) {
        return switch (request) {
            case ManualReviewRequest manual ->
                ResponseEntity.status(HttpStatus.CREATED)
                        .body(ApiResponse.ok(documentReviewService.write(loginUser.id(), versionId, manual)));
            case AiReviewRequest ai -> startAi(loginUser.id(), versionId);
        };
    }

    /** 이미 AI 로 검토한 버전이면 저장된 결과를 200 으로, 아니면 검토를 시작하고 202 를 준다. */
    private ResponseEntity<ApiResponse<?>> startAi(Long userId, Long versionId) {
        Optional<DocumentReviewResponse> reviewed = documentAiReviewService.start(userId, versionId);
        if (reviewed.isPresent()) {
            return ResponseEntity.ok(ApiResponse.ok(reviewed.get()));
        }
        return ResponseEntity.accepted()
                .body(ApiResponse.ok(new ReviewStartResponse(versionId, ReviewStatus.PROCESSING)));
    }

    @GetMapping("/document-versions/{versionId}/review")
    public ApiResponse<DocumentReviewResponse> get(
            @AuthenticationPrincipal LoginUser loginUser, @PathVariable Long versionId) {
        return ApiResponse.ok(documentReviewService.get(loginUser.id(), versionId));
    }

    @PutMapping("/document-reviews/{reviewId}")
    public ApiResponse<DocumentReviewResponse> update(
            @AuthenticationPrincipal LoginUser loginUser,
            @PathVariable Long reviewId,
            @Valid @RequestBody ReviewUpdateRequest request) {
        return ApiResponse.ok(documentReviewService.update(loginUser.id(), reviewId, request));
    }

    /** 고친 내용, 베이스, 커리어 프로필을 한 번에 저장한다 (명세 3-16). */
    @PostMapping("/document-reviews/{reviewId}/confirm")
    public ApiResponse<ReviewConfirmResponse> confirm(
            @AuthenticationPrincipal LoginUser loginUser,
            @PathVariable Long reviewId,
            @Valid @RequestBody ReviewConfirmRequest request) {
        return ApiResponse.ok(documentReviewService.confirm(loginUser.id(), reviewId, request));
    }

    /** 이력서로 커리어 프로필 채우기 시작 (명세 0-F). 이미 AI 결과가 있으면 200 과 결과가 붙은 버전, 아니면 검토를 시작하고 202 를 준다. */
    @PostMapping("/users/me/career-profile/resume-import")
    public ResponseEntity<ApiResponse<ReviewStartResponse>> importResume(
            @AuthenticationPrincipal LoginUser loginUser, @Valid @RequestBody ResumeImportRequest request) {
        Long versionId = request.documentVersionId();
        return documentAiReviewService
                .startResumeImport(loginUser.id(), versionId)
                .map(reviewed -> ResponseEntity.ok(
                        ApiResponse.ok(new ReviewStartResponse(reviewed.documentVersionId(), ReviewStatus.DONE))))
                .orElseGet(() -> ResponseEntity.accepted()
                        .body(ApiResponse.ok(new ReviewStartResponse(versionId, ReviewStatus.PROCESSING))));
    }
}
