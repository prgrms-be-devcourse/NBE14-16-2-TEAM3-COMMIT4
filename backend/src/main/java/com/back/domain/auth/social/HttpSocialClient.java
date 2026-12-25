package com.back.domain.auth.social;

import com.back.domain.auth.config.SocialProperties;
import com.back.domain.user.entity.SocialProvider;
import com.back.global.exception.BusinessException;
import com.back.global.exception.ErrorCode;
import java.net.URI;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.Map;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.NestedExceptionUtils;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 카카오, 네이버, 구글에 인가 코드를 보내 토큰을 받고, 그 토큰으로 사용자 정보를 읽는다. 받은 토큰은 바로 버린다.
 *
 * <p>인가 코드, 토큰, 이메일은 로그에 남기지 않는다.
 */
@Slf4j
@Component
public class HttpSocialClient implements SocialClient {

    private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(3);
    private static final Duration READ_TIMEOUT = Duration.ofSeconds(5);
    private static final String TOKEN_STEP = "토큰";

    private static final Map<SocialProvider, Endpoints> ENDPOINTS = Map.of(
            SocialProvider.KAKAO,
            Endpoints.of("https://kauth.kakao.com/oauth/token", "https://kapi.kakao.com/v2/user/me"),
            SocialProvider.NAVER,
            Endpoints.of("https://nid.naver.com/oauth2.0/token", "https://openapi.naver.com/v1/nid/me"),
            SocialProvider.GOOGLE,
            Endpoints.of("https://oauth2.googleapis.com/token", "https://openidconnect.googleapis.com/v1/userinfo"));

    private final SocialProperties properties;
    private final JsonMapper jsonMapper;
    private final Map<SocialProvider, Endpoints> endpoints;
    private final RestClient restClient;

    @Autowired
    public HttpSocialClient(SocialProperties properties, JsonMapper jsonMapper) {
        this(properties, jsonMapper, ENDPOINTS);
    }

    /** 테스트에서 가짜 서버의 주소를 넣는다. */
    HttpSocialClient(SocialProperties properties, JsonMapper jsonMapper, Map<SocialProvider, Endpoints> endpoints) {
        this.properties = properties;
        this.jsonMapper = jsonMapper;
        this.endpoints = endpoints;
        JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory(
                HttpClient.newBuilder().connectTimeout(CONNECT_TIMEOUT).build());
        requestFactory.setReadTimeout(READ_TIMEOUT);
        this.restClient = RestClient.builder().requestFactory(requestFactory).build();
    }

    @Override
    public SocialProfile fetchProfile(
            SocialProvider provider, String authorizationCode, String redirectUri, String state) {
        SocialProperties.Client client = properties.of(provider);
        if (!client.isConfigured()) {
            log.error("소셜 로그인 키가 없습니다. provider={}", provider);
            throw failed();
        }
        String accessToken = requestToken(provider, client, authorizationCode, redirectUri, state);
        JsonNode body = call(
                provider,
                "사용자 정보",
                restClient
                        .get()
                        .uri(endpoints.get(provider).userInfo())
                        .headers(headers -> headers.setBearerAuth(accessToken)));
        SocialProfile profile = parse(provider, body);
        if (profile.providerUserId() == null) {
            log.warn("소셜 사용자 정보에 ID 가 없습니다. provider={}", provider);
            throw failed();
        }
        return profile;
    }

    private String requestToken(
            SocialProvider provider, SocialProperties.Client client, String code, String redirectUri, String state) {
        MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
        form.add("grant_type", "authorization_code");
        form.add("client_id", client.clientId());
        if (client.clientSecret() != null && !client.clientSecret().isBlank()) {
            form.add("client_secret", client.clientSecret());
        }
        form.add("code", code);
        if (provider == SocialProvider.NAVER) {
            form.add("state", state == null ? "" : state);
        } else {
            form.add("redirect_uri", redirectUri);
        }
        JsonNode body = call(
                provider,
                TOKEN_STEP,
                restClient
                        .post()
                        .uri(endpoints.get(provider).token())
                        .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                        .body(form));
        String accessToken = text(body, "access_token");
        if (accessToken == null) {
            // 네이버는 코드가 틀려도 200 에 error 를 담아 준다.
            logRejected(provider, TOKEN_STEP, 200, body);
            throw failed();
        }
        return accessToken;
    }

    /** 200 이면 본문을 준다. 응답 형식(Content-Type)이 제공자마다 달라 바이트로 받아 직접 읽는다. */
    private JsonNode call(SocialProvider provider, String step, RestClient.RequestHeadersSpec<?> request) {
        try {
            return request.accept(MediaType.APPLICATION_JSON).exchange((req, response) -> {
                int status = response.getStatusCode().value();
                byte[] bytes = response.getBody().readAllBytes();
                if (status != 200) {
                    logRejected(provider, step, status, readOrEmpty(bytes));
                    throw failed();
                }
                return jsonMapper.readTree(bytes);
            });
        } catch (RestClientException | JacksonException e) {
            // 예외 메시지에 응답 원문 (토큰, 프로필) 이 섞일 수 있어 종류만 남긴다.
            log.error(
                    "소셜 쪽 응답을 받지 못했습니다. provider={}, step={}, cause={}",
                    provider,
                    step,
                    NestedExceptionUtils.getMostSpecificCause(e).getClass().getName());
            throw failed();
        }
    }

    private JsonNode readOrEmpty(byte[] bytes) {
        try {
            return jsonMapper.readTree(bytes);
        } catch (JacksonException e) {
            return jsonMapper.createObjectNode();
        }
    }

    /**
     * 만료된 코드는 흔한 일이라 warn, 그 밖은 키나 설정이 틀렸을 수 있어 error 로 남긴다. 네이버는 토큰을 받을 때의 invalid_request 도 흔한 일로 본다.
     */
    private static void logRejected(SocialProvider provider, String step, int status, JsonNode body) {
        String error = text(body, "error");
        String errorCode = text(body, "error_code");
        boolean naverRejectedCode =
                provider == SocialProvider.NAVER && TOKEN_STEP.equals(step) && "invalid_request".equals(error);
        if ("invalid_grant".equals(error) || naverRejectedCode) {
            log.warn("소셜 쪽이 코드를 받아 주지 않았습니다. provider={}, error={}, errorCode={}", provider, error, errorCode);
        } else {
            log.error(
                    "소셜 쪽이 요청을 거절했습니다. provider={}, step={}, status={}, error={}, errorCode={}",
                    provider,
                    step,
                    status,
                    error,
                    errorCode);
        }
    }

    private static SocialProfile parse(SocialProvider provider, JsonNode body) {
        return switch (provider) {
            case KAKAO -> {
                JsonNode account = body.path("kakao_account");
                boolean verified = isTrue(account, "is_email_valid") && isTrue(account, "is_email_verified");
                yield new SocialProfile(
                        text(body, "id"),
                        verified ? text(account, "email") : null,
                        verified,
                        text(account.path("profile"), "nickname"));
            }
            case NAVER -> {
                JsonNode response = body.path("response");
                yield new SocialProfile(
                        text(response, "id"), text(response, "email"), false, text(response, "nickname"));
            }
            case GOOGLE -> {
                boolean verified = isTrue(body, "email_verified");
                yield new SocialProfile(
                        text(body, "sub"), verified ? text(body, "email") : null, verified, text(body, "name"));
            }
        };
    }

    /** 글이나 숫자 값. 없거나 비었으면 null. */
    private static String text(JsonNode node, String field) {
        JsonNode value = node.path(field);
        if (!value.isValueNode() || value.isNull()) {
            return null;
        }
        String text = value.asString();
        return text.isBlank() ? null : text;
    }

    /** 구글은 true 를 글로 주기도 한다. */
    private static boolean isTrue(JsonNode node, String field) {
        return "true".equals(text(node, field));
    }

    private static BusinessException failed() {
        return new BusinessException(ErrorCode.SOCIAL_AUTH_FAILED);
    }

    record Endpoints(URI token, URI userInfo) {

        static Endpoints of(String token, String userInfo) {
            return new Endpoints(URI.create(token), URI.create(userInfo));
        }
    }
}
