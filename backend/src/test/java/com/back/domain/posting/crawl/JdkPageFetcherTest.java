package com.back.domain.posting.crawl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 내 컴퓨터에 띄운 작은 서버로 실제 HttpClient 의 제한을 본다. */
class JdkPageFetcherTest {

    private final JdkPageFetcher fetcher = new JdkPageFetcher(Duration.ofSeconds(1), 10);
    private HttpServer server;

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/big", exchange -> {
            exchange.sendResponseHeaders(200, 100);
            exchange.getResponseBody().write(new byte[100]);
            exchange.close();
        });
        server.createContext("/slow", exchange -> {
            // 머리글만 보내고 본문을 주지 않는다.
            exchange.sendResponseHeaders(200, 5);
            OutputStream body = exchange.getResponseBody();
            body.write(1);
            body.flush();
        });
        server.createContext("/moved", exchange -> {
            exchange.getResponseHeaders().add("Location", "/big");
            exchange.sendResponseHeaders(302, -1);
            exchange.close();
        });
        server.createContext("/echo", exchange -> {
            String received = exchange.getRequestMethod() + " "
                    + exchange.getRequestHeaders().getFirst("prefix") + " "
                    + new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            byte[] answer = received.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, answer.length);
            exchange.getResponseBody().write(answer);
            exchange.close();
        });
        server.start();
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    private URI uri(String path) {
        return URI.create("http://127.0.0.1:" + server.getAddress().getPort() + path);
    }

    @Test
    @DisplayName("크기가 넘으면 실패한다")
    void tooBig() {
        assertThatThrownBy(() -> fetcher.fetch(uri("/big"), "test")).isInstanceOf(PageTooLargeException.class);
    }

    @Test
    @DisplayName("본문이 끝나지 않으면 제한 시간에 끊는다")
    void tooSlow() {
        assertThatThrownBy(() -> fetcher.fetch(uri("/slow"), "test")).isInstanceOf(IOException.class);
    }

    @Test
    @DisplayName("머리글을 붙인 GET 은 머리글을 그대로 보낸다")
    void getsWithHeaders() throws Exception {
        PageFetcher.FetchedPage page = new JdkPageFetcher(Duration.ofSeconds(1), 100)
                .fetch(uri("/echo"), "test", Map.of("prefix", "a.example"));

        assertThat(new String(page.body(), StandardCharsets.UTF_8)).isEqualTo("GET a.example ");
    }

    @Test
    @DisplayName("POST 는 머리글과 글을 그대로 보낸다")
    void posts() throws Exception {
        PageFetcher.FetchedPage page = new JdkPageFetcher(Duration.ofSeconds(1), 100)
                .post(uri("/echo"), "test", Map.of("prefix", "a.example"), "{}");

        assertThat(new String(page.body(), StandardCharsets.UTF_8)).isEqualTo("POST a.example {}");
    }

    @Test
    @DisplayName("다른 주소로 넘기는 응답은 따라가지 않고 그대로 준다")
    void doesNotFollowRedirects() throws Exception {
        PageFetcher.FetchedPage page = fetcher.fetch(uri("/moved"), "test");

        assertThat(page.status()).isEqualTo(302);
        assertThat(page.location()).isEqualTo("/big");
    }
}
