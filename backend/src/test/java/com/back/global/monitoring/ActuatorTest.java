package com.back.global.monitoring;

import static org.assertj.core.api.Assertions.assertThat;

import com.back.support.TestcontainersConfiguration;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalManagementPort;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;

/** 서비스 포트와 관리용 포트를 실제로 띄워, 숫자 주소가 관리용 포트에서만 열리는지 본다. */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        useMainMethod = SpringBootTest.UseMainMethod.ALWAYS,
        // 테스트에서는 숫자 내보내기가 꺼져 있어서 켠다
        properties = {"management.server.port=0", "spring.test.metrics.export=true"})
@ActiveProfiles("test")
@Import(TestcontainersConfiguration.class)
class ActuatorTest {

    private final HttpClient client = HttpClient.newHttpClient();

    @LocalServerPort
    private int serverPort;

    @LocalManagementPort
    private int managementPort;

    @Test
    @DisplayName("관리용 포트에서는 로그인 없이 숫자를 읽고, 요청 수와 응답 시간, 메모리, DB 연결 수가 들어 있다")
    void prometheusOnManagementPort() throws Exception {
        get(serverPort, "/api/v1/health");

        HttpResponse<String> response = get(managementPort, "/actuator/prometheus");

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.body())
                .contains("http_server_requests_seconds_count")
                .contains("http_server_requests_seconds_bucket")
                .contains("uri=\"/api/v1/health\"")
                .contains("jvm_memory_used_bytes")
                .contains("hikaricp_connections_active");
    }

    @Test
    @DisplayName("숫자의 이름표에는 요청한 주소 그대로가 아니라 정해진 틀만 남는다")
    void uriLabelDoesNotKeepRawPath() throws Exception {
        get(serverPort, "/api/v1/nothing/someone@example.com");

        assertThat(get(managementPort, "/actuator/prometheus").body()).doesNotContain("someone");
    }

    @Test
    @DisplayName("서비스 포트에서는 Actuator 주소가 열리지 않는다")
    void closedOnServerPort() throws Exception {
        assertThat(get(serverPort, "/actuator/prometheus").statusCode()).isEqualTo(401);
        assertThat(get(serverPort, "/actuator/health").statusCode()).isEqualTo(401);
    }

    @Test
    @DisplayName("관리용 포트에서도 열기로 한 것 말고는 열리지 않는다")
    void onlyExposedEndpoints() throws Exception {
        assertThat(get(managementPort, "/actuator/health").statusCode()).isEqualTo(200);
        assertThat(get(managementPort, "/actuator/env").statusCode()).isNotEqualTo(200);
        assertThat(get(managementPort, "/actuator/heapdump").statusCode()).isNotEqualTo(200);
    }

    private HttpResponse<String> get(int port, String path) throws IOException, InterruptedException {
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                .build();
        return client.send(request, HttpResponse.BodyHandlers.ofString());
    }
}
