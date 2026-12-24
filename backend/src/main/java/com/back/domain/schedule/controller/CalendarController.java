package com.back.domain.schedule.controller;

import com.back.domain.schedule.dto.CalendarLayer;
import com.back.domain.schedule.dto.CalendarResponse;
import com.back.domain.schedule.service.CalendarService;
import com.back.global.response.ApiResponse;
import com.back.global.security.LoginUser;
import java.time.LocalDate;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1")
@RequiredArgsConstructor
public class CalendarController {

    private final CalendarService calendarService;

    @GetMapping("/calendar")
    public ApiResponse<CalendarResponse> calendar(
            @AuthenticationPrincipal LoginUser loginUser,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(defaultValue = "MY,RECOMMENDED") Set<CalendarLayer> layers) {
        return ApiResponse.ok(calendarService.getEvents(loginUser.id(), from, to, layers));
    }
}
