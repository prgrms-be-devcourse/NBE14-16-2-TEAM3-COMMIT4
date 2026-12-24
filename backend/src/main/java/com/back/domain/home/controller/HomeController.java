package com.back.domain.home.controller;

import com.back.domain.home.dto.HomeResponse;
import com.back.domain.home.service.HomeService;
import com.back.global.response.ApiResponse;
import com.back.global.security.LoginUser;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1")
@RequiredArgsConstructor
public class HomeController {

    private final HomeService homeService;

    @GetMapping("/home")
    public ApiResponse<HomeResponse> home(@AuthenticationPrincipal LoginUser loginUser) {
        return ApiResponse.ok(homeService.getHome(loginUser.id()));
    }
}
