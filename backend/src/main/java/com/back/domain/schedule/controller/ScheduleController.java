package com.back.domain.schedule.controller;

import com.back.domain.schedule.dto.ScheduleCreateRequest;
import com.back.domain.schedule.dto.ScheduleResponse;
import com.back.domain.schedule.dto.ScheduleUpdateRequest;
import com.back.domain.schedule.service.ScheduleService;
import com.back.global.response.ApiResponse;
import com.back.global.security.LoginUser;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1")
@RequiredArgsConstructor
public class ScheduleController {

    private final ScheduleService scheduleService;

    @PostMapping("/applications/{applicationId}/schedules")
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<ScheduleResponse> add(
            @AuthenticationPrincipal LoginUser loginUser,
            @PathVariable Long applicationId,
            @Valid @RequestBody ScheduleCreateRequest request) {
        return ApiResponse.ok(scheduleService.add(loginUser.id(), applicationId, request));
    }

    @PatchMapping("/schedules/{scheduleId}")
    public ApiResponse<ScheduleResponse> update(
            @AuthenticationPrincipal LoginUser loginUser,
            @PathVariable Long scheduleId,
            @Valid @RequestBody ScheduleUpdateRequest request) {
        return ApiResponse.ok(scheduleService.update(loginUser.id(), scheduleId, request));
    }

    @DeleteMapping("/schedules/{scheduleId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@AuthenticationPrincipal LoginUser loginUser, @PathVariable Long scheduleId) {
        scheduleService.delete(loginUser.id(), scheduleId);
    }
}
