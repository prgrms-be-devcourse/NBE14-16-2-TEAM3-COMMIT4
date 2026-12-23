package com.back.global.security;

/**
 * 로그인한 사용자. 컨트롤러에서 {@code @AuthenticationPrincipal LoginUser loginUser}로 받는다.
 *
 * <pre>{@code
 * @GetMapping("/documents")
 * public ApiResponse<...> list(@AuthenticationPrincipal LoginUser loginUser) {
 *     long userId = loginUser.id();
 * }
 * }</pre>
 *
 * @param id 사용자 ID ({@code users.id})
 */
public record LoginUser(long id) {}
