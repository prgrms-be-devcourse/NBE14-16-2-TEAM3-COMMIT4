package com.back.domain.posting.controller;

import com.back.domain.posting.dto.PostingDetailResponse;
import com.back.domain.posting.dto.PostingListResponse;
import com.back.domain.posting.dto.PostingSearchRequest;
import com.back.domain.posting.service.PostingQueryService;
import com.back.global.response.ApiResponse;
import com.back.global.security.LoginUser;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springdoc.core.annotations.ParameterObject;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@Tag(name = "공고")
@RestController
@RequestMapping("/api/v1")
@RequiredArgsConstructor
public class PostingController {

    private final PostingQueryService postingQueryService;

    @Operation(summary = "공고 목록", description = "로그인하지 않아도 볼 수 있다. query 는 회사 이름이나 제목에 든 글자로 찾고, 두 글자부터 받는다.")
    @GetMapping("/postings")
    public ApiResponse<PostingListResponse> list(
            @AuthenticationPrincipal LoginUser loginUser, @Valid @ParameterObject PostingSearchRequest request) {
        return ApiResponse.ok(postingQueryService.getList(loginUser == null ? null : loginUser.id(), request));
    }

    @Operation(summary = "공고 상세", description = "로그인하지 않아도 볼 수 있다.")
    @GetMapping("/postings/{postingId}")
    public ApiResponse<PostingDetailResponse> detail(
            @AuthenticationPrincipal LoginUser loginUser, @PathVariable Long postingId) {
        return ApiResponse.ok(postingQueryService.getDetail(loginUser == null ? null : loginUser.id(), postingId));
    }
}
