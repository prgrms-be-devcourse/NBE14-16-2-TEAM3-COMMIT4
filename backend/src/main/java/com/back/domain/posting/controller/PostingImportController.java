package com.back.domain.posting.controller;

import com.back.domain.posting.dto.PostingImportPreviewRequest;
import com.back.domain.posting.dto.PostingImportPreviewResponse;
import com.back.domain.posting.dto.PostingImportRequest;
import com.back.domain.posting.dto.PostingImportResponse;
import com.back.domain.posting.service.PostingImportService;
import com.back.global.response.ApiResponse;
import com.back.global.security.LoginUser;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@Tag(name = "공고")
@RestController
@RequestMapping("/api/v1/postings/import")
@RequiredArgsConstructor
public class PostingImportController {

    private final PostingImportService postingImportService;

    @Operation(summary = "공고 주소 읽기", description = "주소에서 회사, 제목, 마감일을 읽어 준다. 저장하지 않는다.")
    @PostMapping("/preview")
    public ApiResponse<PostingImportPreviewResponse> preview(
            @AuthenticationPrincipal LoginUser loginUser, @Valid @RequestBody PostingImportPreviewRequest request) {
        return ApiResponse.ok(postingImportService.preview(loginUser.id(), request.url()));
    }

    @Operation(summary = "가져온 공고 추가", description = "가져온 공고는 본인에게만 보이고 바로 담긴다.")
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<PostingImportResponse> add(
            @AuthenticationPrincipal LoginUser loginUser, @Valid @RequestBody PostingImportRequest request) {
        return ApiResponse.ok(postingImportService.add(loginUser.id(), request));
    }
}
