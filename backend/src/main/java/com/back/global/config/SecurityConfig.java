package com.back.global.config;

import com.back.global.exception.ErrorCode;
import com.back.global.security.JwtAuthenticationFilter;
import com.back.global.security.JwtProvider;
import jakarta.servlet.http.HttpServletRequest;
import java.util.Arrays;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.util.matcher.RequestMatcher;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;

/**
 * 보안 기본 설정. 확인용 주소, API 문서, 개발용 토큰 주소만 열고 나머지는 로그인을 요구한다.
 *
 * <p>로그인 검사는 {@link JwtAuthenticationFilter}가 한다. 토큰이 없거나 잘못되면 {@link SecurityErrorHandler}가 401
 * (LOGIN_REQUIRED, TOKEN_EXPIRED, INVALID_TOKEN)으로 응답한다. 토큰 없이 부를 수 있는 API(명세의 '공개')는 PUBLIC_PATHS 에
 * 더한다.
 */
@Configuration
@RequiredArgsConstructor
public class SecurityConfig {

    private static final String[] PUBLIC_PATHS = {
        "/api/v1/health",
        "/swagger-ui.html",
        "/swagger-ui/**",
        "/v3/api-docs/**",
        // 가입 코드 보내기와 가입 (명세 1-1, 1-2)
        "/api/v1/auth/email-codes",
        "/api/v1/auth/signup",
        // 로그인, 토큰 다시 받기, 로그아웃 (명세 1-3, 1-4, 1-5).
        // 로그아웃은 쿠키만 보고 지운다. Access 토큰이 만료된 뒤에도 로그아웃되어야 하기 때문이다.
        "/api/v1/auth/login",
        "/api/v1/auth/token/refresh",
        "/api/v1/auth/logout",
        // 비밀번호 재설정 메일 보내기와 새 비밀번호 정하기 (명세 1-8, 1-9)
        "/api/v1/auth/password-reset",
        "/api/v1/auth/password-reset/confirm",
        // 화면에서 고를 보기 (기준 데이터)
        "/api/v1/skills",
        "/api/v1/regions",
        "/api/v1/talent-tags",
        // 개발용 토큰 받기. 컨트롤러가 local 프로필에만 있어서 다른 환경에서는 404 다.
        "/api/v1/dev/token"
    };

    /** 소셜 로그인과 소셜 가입 마치기 (명세 1-6, 1-7). 같은 깊이에 API 가 늘어도 저절로 공개되지 않게 하나씩 적는다. */
    private static final RequestMatcher SOCIAL_LOGIN = PathPatternRequestMatcher.withDefaults()
            .matcher(HttpMethod.POST, "/api/v1/auth/social/{name:kakao|naver|google|signup}");

    private static final RequestMatcher POSTING_LIST =
            PathPatternRequestMatcher.withDefaults().matcher(HttpMethod.GET, "/api/v1/postings");

    private static final RequestMatcher POSTING_DETAIL =
            PathPatternRequestMatcher.withDefaults().matcher(HttpMethod.GET, "/api/v1/postings/*");

    private final CorsProperties corsProperties;
    private final SecurityErrorHandler securityErrorHandler;
    private final JwtProvider jwtProvider;

    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity http) throws Exception {
        http.csrf(AbstractHttpConfigurer::disable)
                .formLogin(AbstractHttpConfigurer::disable)
                .httpBasic(AbstractHttpConfigurer::disable)
                .cors(Customizer.withDefaults())
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(auth -> auth.requestMatchers(PUBLIC_PATHS)
                        .permitAll()
                        .requestMatchers(SOCIAL_LOGIN)
                        .permitAll()
                        // 공고 목록은 로그인 없이 본다. 내 것을 보는 view(SAVED, RECOMMENDED)는 열지 않는다.
                        .requestMatchers(SecurityConfig::isPublicPostingList)
                        .permitAll()
                        .requestMatchers(SecurityConfig::isPublicPostingDetail)
                        .permitAll()
                        .anyRequest()
                        .authenticated())
                .exceptionHandling(handler -> handler.authenticationEntryPoint(securityErrorHandler)
                        .accessDeniedHandler(securityErrorHandler))
                .addFilterBefore(new JwtAuthenticationFilter(jwtProvider), UsernamePasswordAuthenticationFilter.class);
        return http.build();
    }

    private static boolean isPublicPostingList(HttpServletRequest request) {
        // 파라미터는 주소가 맞을 때만 읽는다. multipart 요청에서 읽으면 보안 필터가 본문까지 읽어, 큰 파일 오류가 공통 형식으로 나가지 않는다.
        if (!POSTING_LIST.matches(request) || isTokenExpired(request)) {
            return false;
        }
        String[] views = request.getParameterValues("view");
        return views == null || Arrays.stream(views).allMatch("ALL"::equals);
    }

    private static boolean isPublicPostingDetail(HttpServletRequest request) {
        return POSTING_DETAIL.matches(request) && !isTokenExpired(request);
    }

    // 만료된 토큰은 공개로 보지 않아 401 TOKEN_EXPIRED 가 나간다 (명세 0-1). 프론트가 토큰을 새로 받아 다시 부른다.
    private static boolean isTokenExpired(HttpServletRequest request) {
        return request.getAttribute(JwtAuthenticationFilter.AUTH_ERROR_ATTRIBUTE) == ErrorCode.TOKEN_EXPIRED;
    }

    @Bean
    public CorsConfigurationSource corsConfigurationSource() {
        CorsConfiguration config = new CorsConfiguration();
        config.setAllowedOrigins(corsProperties.allowedOrigins());
        config.setAllowedMethods(List.of("GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS"));
        config.setAllowedHeaders(List.of("*"));
        config.setAllowCredentials(true);
        config.setMaxAge(3600L);

        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/api/**", config);
        return source;
    }
}
