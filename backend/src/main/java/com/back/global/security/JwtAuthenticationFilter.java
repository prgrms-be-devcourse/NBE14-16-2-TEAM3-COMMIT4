package com.back.global.security;

import com.back.global.exception.BusinessException;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.context.RequestAttributeSecurityContextRepository;
import org.springframework.security.web.context.SecurityContextRepository;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * {@code Authorization: Bearer <토큰>} 헤더를 읽어 로그인한 사용자를 정한다.
 *
 * <ul>
 *   <li>헤더가 없으면 로그인하지 않은 요청으로 그냥 넘긴다. 공개 API는 그대로 돌고, 로그인 API는 401 LOGIN_REQUIRED.
 *   <li>토큰이 만료됐거나 잘못됐으면 그 이유를 요청에 적어 두고 로그인하지 않은 요청으로 넘긴다. 로그인 API에서
 *       {@link com.back.global.config.SecurityErrorHandler}가 TOKEN_EXPIRED 나 INVALID_TOKEN 으로 응답한다.
 * </ul>
 *
 * <p>빈으로 등록하지 않는다. 빈이면 스프링 부트가 일반 서블릿 필터로도 한 번 더 걸기 때문에 {@link
 * com.back.global.config.SecurityConfig}에서 직접 만들어 보안 필터 체인에만 넣는다.
 */
@RequiredArgsConstructor
public class JwtAuthenticationFilter extends OncePerRequestFilter {

    /** 토큰 검사에 실패한 이유({@link com.back.global.exception.ErrorCode})를 담는 요청 속성 이름. */
    public static final String AUTH_ERROR_ATTRIBUTE = JwtAuthenticationFilter.class.getName() + ".error";

    private static final String BEARER_PREFIX = "Bearer ";

    private final JwtProvider jwtProvider;
    private final SecurityContextRepository securityContextRepository = new RequestAttributeSecurityContextRepository();

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String token = resolveToken(request);
        if (token != null) {
            try {
                long userId = jwtProvider.parseAccessToken(token);
                authenticate(new LoginUser(userId), request, response);
            } catch (BusinessException e) {
                SecurityContextHolder.clearContext();
                request.setAttribute(AUTH_ERROR_ATTRIBUTE, e.getErrorCode());
            }
        }
        chain.doFilter(request, response);
    }

    private static String resolveToken(HttpServletRequest request) {
        String header = request.getHeader(HttpHeaders.AUTHORIZATION);
        if (header == null || !header.regionMatches(true, 0, BEARER_PREFIX, 0, BEARER_PREFIX.length())) {
            return null;
        }
        String token = header.substring(BEARER_PREFIX.length()).trim();
        return token.isEmpty() ? null : token;
    }

    private void authenticate(LoginUser loginUser, HttpServletRequest request, HttpServletResponse response) {
        UsernamePasswordAuthenticationToken authentication =
                UsernamePasswordAuthenticationToken.authenticated(loginUser, null, List.of());
        SecurityContext context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(authentication);
        SecurityContextHolder.setContext(context);
        // 비동기 응답(CompletableFuture, SseEmitter 등)은 보안 필터를 한 번 더 지나는데, 이 필터는 그때 다시 돌지 않는다.
        // 요청에 로그인 정보를 남겨 두면 그때 Spring Security 가 이것을 읽어 같은 사용자로 본다.
        securityContextRepository.saveContext(context, request, response);
    }
}
