package com.back.domain.user.controller;

import com.back.domain.auth.controller.RefreshTokenCookie;
import com.back.domain.user.service.WithdrawalService;
import com.back.global.security.LoginUser;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** 회원 탈퇴 (명세 1-13). */
@RestController
@RequestMapping("/api/v1/users/me")
@RequiredArgsConstructor
public class WithdrawalController {

    private final WithdrawalService withdrawalService;
    private final RefreshTokenCookie refreshTokenCookie;

    /** 1-13. 계정과 데이터를 모두 지우고 쿠키를 지운다. 확인 창은 프론트가 띄운다. 두 번 눌러도 204. */
    @DeleteMapping
    public ResponseEntity<Void> withdraw(@AuthenticationPrincipal LoginUser loginUser) {
        withdrawalService.withdraw(loginUser.id());
        return ResponseEntity.noContent()
                .header(HttpHeaders.SET_COOKIE, refreshTokenCookie.expire().toString())
                .build();
    }
}
