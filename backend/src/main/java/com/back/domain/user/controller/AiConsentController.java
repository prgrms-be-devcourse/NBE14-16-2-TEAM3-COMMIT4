package com.back.domain.user.controller;

import com.back.domain.user.service.AiConsentService;
import com.back.global.security.LoginUser;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** 외부 AI 처리 동의 (명세 4-4). */
@RestController
@RequestMapping("/api/v1/users/me")
@RequiredArgsConstructor
public class AiConsentController {

    private final AiConsentService aiConsentService;

    /** 4-4. AI 기능을 처음 쓸 때 받는다. 두 번 눌러도 204. */
    @PostMapping("/ai-consent")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void consent(@AuthenticationPrincipal LoginUser loginUser) {
        aiConsentService.consent(loginUser.id());
    }
}
