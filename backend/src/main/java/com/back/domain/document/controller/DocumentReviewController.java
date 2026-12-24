package com.back.domain.document.controller;

import com.back.domain.document.dto.DocumentReviewResponse;
import com.back.domain.document.dto.ManualReviewRequest;
import com.back.domain.document.dto.ReviewUpdateRequest;
import com.back.domain.document.service.DocumentReviewService;
import com.back.global.response.ApiResponse;
import com.back.global.security.LoginUser;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1")
@RequiredArgsConstructor
public class DocumentReviewController {

    private final DocumentReviewService documentReviewService;

    @PostMapping("/document-versions/{versionId}/reviews")
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<DocumentReviewResponse> write(
            @AuthenticationPrincipal LoginUser loginUser,
            @PathVariable Long versionId,
            @Valid @RequestBody ManualReviewRequest request) {
        return ApiResponse.ok(documentReviewService.write(loginUser.id(), versionId, request));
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
}
