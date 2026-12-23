package com.back.global.security;

import com.back.global.response.ApiResponse;
import org.springframework.context.annotation.Profile;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 내 컴퓨터(local 프로필)에서만 쓰는 개발용 주소. 로그인 API가 생기기 전에 로그인이 필요한 API를 시험해 볼 수 있게 한다.
 *
 * <ul>
 *   <li>{@code POST /api/v1/dev/token}: 개발용 테스트 계정({@link DevAccount})의 Access 토큰을 준다.
 *   <li>{@code POST /api/v1/dev/token?userId=5}: 그 사용자 ID의 토큰을 준다. users 에 있는지는 보지 않는다.
 *   <li>{@code GET /api/v1/dev/me}: 보낸 토큰으로 읽은 사용자 ID를 돌려준다. 토큰이 잘 붙는지 확인할 때 쓴다.
 * </ul>
 *
 * <p>배포 환경에서는 이 컨트롤러가 없어 404 다.
 */
@Profile("local")
@RestController
@RequestMapping("/api/v1/dev")
public class DevTokenController {

    private final JwtProvider jwtProvider;
    private final DevAccount devAccount;

    public DevTokenController(JwtProvider jwtProvider, DevAccount devAccount) {
        this.jwtProvider = jwtProvider;
        this.devAccount = devAccount;
    }

    @PostMapping("/token")
    public ApiResponse<DevTokenResponse> token(@RequestParam(required = false) Long userId) {
        long id = userId != null ? userId : devAccount.id();
        return ApiResponse.ok(new DevTokenResponse(id, jwtProvider.createAccessToken(id)));
    }

    @GetMapping("/me")
    public ApiResponse<DevMeResponse> me(@AuthenticationPrincipal LoginUser loginUser) {
        return ApiResponse.ok(new DevMeResponse(loginUser.id()));
    }

    public record DevTokenResponse(long userId, String accessToken) {}

    public record DevMeResponse(long userId) {}
}
