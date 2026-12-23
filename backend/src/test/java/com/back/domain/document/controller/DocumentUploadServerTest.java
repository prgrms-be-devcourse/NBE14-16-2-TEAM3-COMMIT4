package com.back.domain.document.controller;

import static com.back.domain.document.support.DocumentFixture.MB;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.back.domain.document.support.DocumentFixture;
import com.back.domain.document.support.TestFiles;
import com.back.global.security.JwtProvider;
import com.back.support.IntegrationTest;
import java.io.ByteArrayOutputStream;
import java.net.BindException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;

/** 업로드 크기 제한은 MockMvc 가 검사하지 않아서 실제 서버(톰캣)를 띄워 확인한다. */
@IntegrationTest
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        // @SpringBootTest 를 다시 붙이면 @IntegrationTest 의 설정을 덮어쓰므로, main 을 거치는 설정(시간대)도 다시 적는다
        useMainMethod = SpringBootTest.UseMainMethod.ALWAYS,
        // 주소를 정하지 않으면 다른 프로그램이 127.0.0.1 에서 쓰는 포트를 받아, 요청이 그 프로그램으로 갈 수 있다
        properties = "server.address=127.0.0.1")
class DocumentUploadServerTest {

    private static final String BOUNDARY = "test-boundary";
    private static final int MAX_FILE_BYTES = (int) (30 * MB);

    @LocalServerPort
    private int port;

    @Autowired
    private JwtProvider jwtProvider;

    @Autowired
    private JdbcTemplate jdbc;

    private DocumentFixture fixture;
    private Long userId;

    @BeforeEach
    void setUp(@Value("${app.storage.path}") String folder) throws Exception {
        fixture = new DocumentFixture(jdbc, folder);
        userId = fixture.createUser();
    }

    @AfterEach
    void tearDown() throws Exception {
        fixture.clean();
    }

    @Test
    @DisplayName("이 서버가 쓰는 포트를 다른 프로그램이 127.0.0.1 에서 함께 쓸 수 없다")
    void portIsNotShared() {
        assertThatThrownBy(() -> new ServerSocket(port, 1, InetAddress.getByName("127.0.0.1")).close())
                .isInstanceOf(BindException.class);
    }

    @Test
    @DisplayName("정확히 30MB 인 파일은 올라가고, 한글 파일 이름도 깨지지 않는다. 큰 HTML 이라 글자는 뽑지 않는다")
    void exactly30Mb() throws Exception {
        HttpResponse<String> response = upload(TestFiles.htmlOfSize(MAX_FILE_BYTES));

        assertThat(response.statusCode()).isEqualTo(201);
        assertThat(response.body()).contains("\"fileName\":\"이력서.html\"", "\"extractFailed\":true");
        assertThat(fixture.files())
                .singleElement()
                .satisfies(file -> assertThat(file).hasSize(MAX_FILE_BYTES));
    }

    // 30MB + 1바이트는 서비스가, 31MB 를 넘으면 스프링이 막는다. 어느 쪽이든 응답이 같아야 한다.
    @ParameterizedTest(name = "{0} 바이트")
    @ValueSource(ints = {30 * 1024 * 1024 + 1, 31 * 1024 * 1024 + 1, 40 * 1024 * 1024, 90 * 1024 * 1024})
    @DisplayName("30MB 를 넘으면 연결이 끊기지 않고 413 FILE_TOO_LARGE 를 받는다")
    void over30Mb(int size) throws Exception {
        HttpResponse<String> response = upload(TestFiles.htmlOfSize(size));

        assertThat(response.statusCode()).isEqualTo(413);
        assertThat(response.body()).contains("\"code\":\"FILE_TOO_LARGE\"");
        assertThat(fixture.files()).isEmpty();
        assertThat(fixture.count("stored_files")).isZero();
    }

    private HttpResponse<String> upload(byte[] file) throws Exception {
        ByteArrayOutputStream body = new ByteArrayOutputStream(file.length + 1024);
        body.write((part("docType", "RESUME") + part("name", "이력서") + "--" + BOUNDARY
                        + "\r\nContent-Disposition: form-data; name=\"file\"; filename=\"이력서.html\"\r\n"
                        + "Content-Type: text/html\r\n\r\n")
                .getBytes(StandardCharsets.UTF_8));
        body.write(file);
        body.write(("\r\n--" + BOUNDARY + "--\r\n").getBytes(StandardCharsets.UTF_8));
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/v1/documents"))
                .header("Content-Type", "multipart/form-data; boundary=" + BOUNDARY)
                .header("Authorization", "Bearer " + jwtProvider.createAccessToken(userId))
                .POST(HttpRequest.BodyPublishers.ofByteArray(body.toByteArray()))
                .build();
        try (HttpClient client =
                HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build()) {
            return client.send(request, HttpResponse.BodyHandlers.ofString());
        }
    }

    private static String part(String name, String value) {
        return "--" + BOUNDARY + "\r\nContent-Disposition: form-data; name=\"" + name + "\"\r\n\r\n" + value + "\r\n";
    }
}
