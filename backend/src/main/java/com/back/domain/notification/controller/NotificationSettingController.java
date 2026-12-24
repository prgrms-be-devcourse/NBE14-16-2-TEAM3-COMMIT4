package com.back.domain.notification.controller;

import com.back.domain.notification.dto.NotificationSettingRequest;
import com.back.domain.notification.dto.NotificationSettingResponse;
import com.back.domain.notification.service.NotificationSettingService;
import com.back.global.response.ApiResponse;
import com.back.global.security.LoginUser;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/users/me/notification-settings")
@RequiredArgsConstructor
public class NotificationSettingController {

    private final NotificationSettingService notificationSettingService;

    @GetMapping
    public ApiResponse<NotificationSettingResponse> get(@AuthenticationPrincipal LoginUser loginUser) {
        return ApiResponse.ok(notificationSettingService.get(loginUser.id()));
    }

    @PutMapping
    public ApiResponse<NotificationSettingResponse> save(
            @AuthenticationPrincipal LoginUser loginUser, @Valid @RequestBody NotificationSettingRequest request) {
        return ApiResponse.ok(notificationSettingService.save(loginUser.id(), request));
    }
}
