package com.back.domain.auth.social;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.back.domain.auth.config.SocialProperties;
import com.back.domain.auth.social.HttpSocialClient.Endpoints;
import com.back.domain.user.entity.SocialProvider;
import com.back.global.exception.BusinessException;
import com.back.global.exception.ErrorCode;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import java.util.stream.Collectors;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import tools.jackson.databind.json.JsonMapper;

/** 소셜 쪽 서버를 흉내 낸 서버로, 보내는 요청과 응답 읽기를 확인한다. */
@ExtendWith(OutputCaptureExtension.class)
class HttpSocialClientTest {

    private static final String REDIRECT = "http://localhost:3000/oauth/callback?a=1&b=2";
    private static final String TOKEN_OK = "{\"access_token\": \"token-123\", \"token_type\": \"bearer\"}";

    private HttpServer server;
    private HttpSocialClient client;
    private int tokenStatus = 200;
    private String tokenBody = TOKEN_OK;
    private int userStatus = 200;
    private String userBody = "{}";
    private Map<String, String> tokenForm;
    private String userAuthorization;

    @BeforeEach
    void setUp() throws IOException {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/token", exchange -> {
            tokenForm = readForm(exchange);
            respond(exchange, tokenStatus, tokenBody);
        });
        server.createContext("/me", exchange -> {
            userAuthorization = exchange.getRequestHeaders().getFirst("Authorization");
            respond(exchange, userStatus, userBody);
        });
        server.start();
        client = client("id-1", "secret-1");
    }

    @AfterEach
    void tearDown() {
        server.stop(0);
    }

    @Test
    @DisplayName("카카오: 숫자 ID 와 인증된 이메일, 닉네임을 읽는다")
    void kakao() {
        userBody = kakaoBody("true", "true");

        SocialProfile profile = fetch(SocialProvider.KAKAO);

        assertThat(profile).isEqualTo(new SocialProfile("4242424242", "jiwon@kakao.com", true, "지원"));
        assertThat(userAuthorization).isEqualTo("Bearer token-123");
        assertThat(tokenForm)
                .containsExactlyInAnyOrderEntriesOf(Map.of(
                        "grant_type",
                        "authorization_code",
                        "client_id",
                        "id-1",
                        "client_secret",
                        "secret-1",
                        "code",
                        "code+/=1",
                        "redirect_uri",
                        REDIRECT));
    }

    @Test
    @DisplayName("카카오: 인증되지 않았거나 만료된 이메일, 동의하지 않은 이메일은 없는 것으로 본다")
    void kakaoUnusableEmail() {
        userBody = kakaoBody("false", "true");
        assertThat(fetch(SocialProvider.KAKAO).email()).isNull();
        userBody = kakaoBody("true", "false");
        assertThat(fetch(SocialProvider.KAKAO).email()).isNull();
        userBody = "{\"id\": 1, \"kakao_account\": {\"email_needs_agreement\": true}}";
        assertThat(fetch(SocialProvider.KAKAO)).isEqualTo(new SocialProfile("1", null, false, null));
    }

    @Test
    @DisplayName("카카오: 시크릿을 쓰지 않으면 보내지 않는다")
    void kakaoWithoutSecret() {
        client = client("id-1", "");
        userBody = kakaoBody("true", "true");

        fetch(SocialProvider.KAKAO);

        assertThat(tokenForm).doesNotContainKey("client_secret");
    }

    @Test
    @DisplayName("네이버: response 안의 값을 읽고 state 를 보낸다. 이메일은 인증됐다고 보지 않는다")
    void naver() {
        userBody = """
                {"resultcode": "00", "message": "success",
                 "response": {"id": "Ab_c-1", "email": "jiwon@naver.com", "nickname": "지원"}}
                """;

        assertThat(fetch(SocialProvider.NAVER)).isEqualTo(new SocialProfile("Ab_c-1", "jiwon@naver.com", false, "지원"));
        assertThat(tokenForm).containsEntry("state", "state-1").containsEntry("code", "code+/=1");
    }

    @Test
    @DisplayName("구글: sub 와 인증된 이메일을 읽는다. email_verified 가 글이어도 된다")
    void google() {
        userBody =
                "{\"sub\": \"1099\", \"email\": \"jiwon@gmail.com\", \"email_verified\": \"true\", \"name\": \"Jiwon Kim\"}";
        assertThat(fetch(SocialProvider.GOOGLE))
                .isEqualTo(new SocialProfile("1099", "jiwon@gmail.com", true, "Jiwon Kim"));

        userBody = "{\"sub\": \"1099\", \"email\": \"jiwon@gmail.com\", \"email_verified\": false}";
        assertThat(fetch(SocialProvider.GOOGLE)).isEqualTo(new SocialProfile("1099", null, false, null));
    }

    @ParameterizedTest
    @EnumSource(SocialProvider.class)
    @DisplayName("코드를 받아 주지 않으면 SOCIAL_AUTH_FAILED. 200 에 error 를 담아 줘도 같다")
    void rejectedCode(SocialProvider provider) {
        tokenBody = "{\"error\": \"invalid_grant\", \"error_description\": \"bad code\"}";
        tokenStatus = 400;
        assertFailed(provider);
        tokenStatus = 200;
        assertFailed(provider);
    }

    @Test
    @DisplayName("사용자 정보가 401 이거나, ID 가 없거나, JSON 이 아니거나, 서버에 닿지 않아도 SOCIAL_AUTH_FAILED")
    void brokenResponses() {
        userStatus = 401;
        assertFailed(SocialProvider.KAKAO);
        userStatus = 200;
        assertFailed(SocialProvider.KAKAO);
        userBody = "<html>점검 중</html>";
        assertFailed(SocialProvider.KAKAO);
        server.stop(0);
        assertFailed(SocialProvider.KAKAO);
    }

    @Test
    @DisplayName("키가 없으면 요청을 보내지 않고 SOCIAL_AUTH_FAILED")
    void notConfigured() {
        client = client("", "");
        assertFailed(SocialProvider.GOOGLE);
        assertThat(tokenForm).isNull();
    }

    @Test
    @DisplayName("invalid_request 는 네이버 토큰 단계에서만 warn 이고, 다른 곳에서는 error 로 남긴다")
    void invalidRequestLogLevel(CapturedOutput output) {
        tokenBody = "{\"error\": \"invalid_request\"}";
        assertFailed(SocialProvider.NAVER);
        assertThat(output).contains("WARN").doesNotContain("ERROR");

        assertFailed(SocialProvider.KAKAO);
        assertThat(output).containsOnlyOnce("ERROR");

        tokenBody = TOKEN_OK;
        userStatus = 400;
        userBody = "{\"error\": \"invalid_request\"}";
        assertFailed(SocialProvider.NAVER);
        assertThat(output.getOut().split("ERROR", -1)).hasSize(3);
    }

    @Test
    @DisplayName("코드, 토큰, 시크릿, 이메일은 로그에 남지 않는다")
    void noSecretsInLog(CapturedOutput output) {
        userBody = kakaoBody("true", "true");
        fetch(SocialProvider.KAKAO);
        userStatus = 500;
        assertFailed(SocialProvider.KAKAO);
        tokenStatus = 400;
        tokenBody = "{\"error\": \"invalid_client\", \"error_description\": \"secret-1\"}";
        assertFailed(SocialProvider.KAKAO);

        assertThat(output)
                .contains("invalid_client")
                .doesNotContain("code+/=1", "token-123", "secret-1", "jiwon@kakao.com");
    }

    @Test
    @DisplayName("응답이 깨진 JSON 이면 그 안의 값을 로그에 남기지 않고 예외 종류만 남긴다")
    void noResponseTextInLog(CapturedOutput output) {
        tokenBody = "{\"access_token\": leaked-token}";
        assertFailed(SocialProvider.KAKAO);
        tokenBody = TOKEN_OK;
        userBody = "{\"id\": leaked-profile}";
        assertFailed(SocialProvider.KAKAO);

        assertThat(output).contains("cause=", "KAKAO").doesNotContain("leaked");
    }

    private void assertFailed(SocialProvider provider) {
        assertThatThrownBy(() -> fetch(provider))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.SOCIAL_AUTH_FAILED));
    }

    private SocialProfile fetch(SocialProvider provider) {
        return client.fetchProfile(provider, "code+/=1", REDIRECT, "state-1");
    }

    private HttpSocialClient client(String id, String secret) {
        SocialProperties.Client keys = new SocialProperties.Client(id, secret);
        String base = "http://127.0.0.1:" + server.getAddress().getPort();
        Map<SocialProvider, Endpoints> endpoints = Arrays.stream(SocialProvider.values())
                .collect(Collectors.toMap(p -> p, p -> Endpoints.of(base + "/token", base + "/me")));
        return new HttpSocialClient(
                new SocialProperties(keys, keys, keys), JsonMapper.builder().build(), endpoints);
    }

    private static String kakaoBody(String valid, String verified) {
        return """
                {"id": 4242424242, "kakao_account": {"email": "jiwon@kakao.com", "is_email_valid": %s,
                 "is_email_verified": %s, "profile": {"nickname": "지원"}}}
                """.formatted(valid, verified);
    }

    private static Map<String, String> readForm(HttpExchange exchange) throws IOException {
        Map<String, String> form = new HashMap<>();
        String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
        for (String pair : body.split("&")) {
            String[] keyValue = pair.split("=", 2);
            form.put(keyValue[0], URLDecoder.decode(keyValue[1], StandardCharsets.UTF_8));
        }
        return form;
    }

    private static void respond(HttpExchange exchange, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        // 글자 인코딩을 적지 않은 text/json 으로 와도 한글이 깨지지 않아야 한다.
        exchange.getResponseHeaders().set("Content-Type", "text/json");
        exchange.sendResponseHeaders(status, bytes.length);
        exchange.getResponseBody().write(bytes);
        exchange.close();
    }
}
