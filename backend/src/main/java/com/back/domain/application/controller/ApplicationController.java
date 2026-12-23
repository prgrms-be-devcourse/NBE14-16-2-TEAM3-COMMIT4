package com.back.domain.application.controller;

import com.back.domain.application.dto.ApplicationCreateRequest;
import com.back.domain.application.dto.ApplicationSummaryResponse;
import com.back.domain.application.service.ApplicationService;
import com.back.global.response.ApiResponse;
import com.back.global.security.LoginUser;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1")
@RequiredArgsConstructor
public class ApplicationController {

    private final ApplicationService applicationService;

    @PostMapping("/applications")
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<ApplicationSummaryResponse> save(
            @AuthenticationPrincipal LoginUser loginUser, @Valid @RequestBody ApplicationCreateRequest request) {
        return ApiResponse.ok(applicationService.save(loginUser.id(), request.postingId()));
    }
}
