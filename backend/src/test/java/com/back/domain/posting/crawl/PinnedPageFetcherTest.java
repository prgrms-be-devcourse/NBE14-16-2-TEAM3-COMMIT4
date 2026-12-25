package com.back.domain.posting.crawl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sun.net.httpserver.HttpHandler;
import com.sun.net.httpserver.HttpServer;
import com.sun.net.httpserver.HttpsConfigurator;
import com.sun.net.httpserver.HttpsServer;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Predicate;
import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManagerFactory;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class PinnedPageFetcherTest {

    private static final Predicate<InetAddress> ANY = address -> true;

    private final AtomicInteger hits = new AtomicInteger();
    private final HostResolver loopback = host -> List.of(InetAddress.getByName("127.0.0.1"));
    private HttpServer server;

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        serve(server, "/page", exchange -> {
            byte[] body = (exchange.getRequestHeaders().getFirst("Host") + " "
                            + exchange.getRequestHeaders().getFirst("User-Agent"))
                    .getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "text/plain");
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        serve(server, "/big", exchange -> {
            exchange.sendResponseHeaders(200, 100);
            exchange.getResponseBody().write(new byte[100]);
            exchange.close();
        });
        serve(server, "/slow", exchange -> {
            // 머리글만 보내고 본문을 주지 않는다.
            exchange.sendResponseHeaders(200, 5);
            OutputStream body = exchange.getResponseBody();
            body.write(1);
            body.flush();
        });
        serve(server, "/moved", exchange -> {
            exchange.getResponseHeaders().add("Location", "/page");
            exchange.sendResponseHeaders(302, -1);
            exchange.close();
        });
        serve(server, "/moved-korean", exchange -> {
            // 한글을 인코딩하지 않고 UTF-8 바이트 그대로 보내는 서버
            exchange.getResponseHeaders()
                    .add(
                            "Location",
                            new String("/채용?q=%20".getBytes(StandardCharsets.UTF_8), StandardCharsets.ISO_8859_1));
            exchange.sendResponseHeaders(302, -1);
            exchange.close();
        });
        server.start();
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    private void serve(HttpServer target, String path, HttpHandler handler) {
        target.createContext(path, exchange -> {
            hits.incrementAndGet();
            handler.handle(exchange);
        });
    }

    private PinnedPageFetcher fetcher(HostResolver resolver, Predicate<InetAddress> allowed) {
        return new PinnedPageFetcher(resolver, allowed, null, Duration.ofSeconds(1), 90);
    }

    private URI uri(String host, String path) {
        return URI.create("http://" + host + ":" + server.getAddress().getPort() + path);
    }

    @Test
    @DisplayName("이름 풀이가 준 IP 로 접속하고 Host 머리글은 원래 이름이다")
    void connectsToResolvedAddress() throws Exception {
        PageFetcher.FetchedPage page = fetcher(loopback, ANY).fetch(uri("pinned.test", "/page"), "test-agent");

        assertThat(page.status()).isEqualTo(200);
        assertThat(page.contentType()).isEqualTo("text/plain");
        assertThat(new String(page.body(), StandardCharsets.UTF_8))
                .isEqualTo("pinned.test:" + server.getAddress().getPort() + " test-agent");
    }

    @Test
    @DisplayName("앞의 검사에는 바깥 IP 를, 접속할 때는 안쪽 IP 를 주면 접속하지 않는다")
    void rejectsChangedAnswer() throws Exception {
        AtomicInteger asked = new AtomicInteger();
        HostResolver changing =
                host -> List.of(InetAddress.getByName(asked.getAndIncrement() == 0 ? "93.184.216.34" : "127.0.0.1"));
        assertThat(new PublicAddress(changing).allows(URI.create("https://pinned.test/")))
                .isTrue();

        PinnedPageFetcher fetcher = fetcher(changing, PublicAddress::isPublic);

        assertThatThrownBy(() -> fetcher.fetch(uri("pinned.test", "/page"), "test"))
                .isInstanceOf(IOException.class);
        assertThat(hits).hasValue(0);
        // 접속할 때 다시 물었고, 그 답 때문에 거절했다.
        assertThat(asked).hasValue(2);
    }

    @Test
    @DisplayName("IP 를 직접 적어도 접속 때 검사한다")
    void rejectsInternalLiteral() {
        PinnedPageFetcher fetcher = fetcher(host -> List.of(InetAddress.getByName(host)), PublicAddress::isPublic);

        assertThatThrownBy(() -> fetcher.fetch(uri("127.0.0.1", "/page"), "test"))
                .isInstanceOf(IOException.class);
        assertThat(hits).hasValue(0);
    }

    @Test
    @DisplayName("크기가 넘으면 실패한다")
    void tooBig() {
        assertThatThrownBy(() -> fetcher(loopback, ANY).fetch(uri("pinned.test", "/big"), "test"))
                .isInstanceOf(PageTooLargeException.class);
    }

    @Test
    @DisplayName("본문이 끝나지 않으면 제한 시간에 끊고, 끊긴 연결은 자리를 남기지 않는다")
    void tooSlow() throws Exception {
        PinnedPageFetcher fetcher = fetcher(loopback, ANY);
        // 호스트 하나의 연결 자리(10개)보다 많이 반복한다.
        for (int i = 0; i < 11; i++) {
            long started = System.nanoTime();
            assertThatThrownBy(() -> fetcher.fetch(uri("pinned.test", "/slow"), "test"))
                    .isInstanceOf(IOException.class);
            assertThat(System.nanoTime() - started).isLessThan(TimeUnit.SECONDS.toNanos(3));
        }
        // 자리를 얻지 못해 실패한 것이 아니라 모두 서버까지 갔다.
        assertThat(hits).hasValue(11);
        assertPageReadable(fetcher);
    }

    @Test
    @DisplayName("정상으로 읽거나 본문을 다 읽지 않고 그만둔 연결도 자리를 남기지 않는다")
    void returnsSlots() throws Exception {
        PinnedPageFetcher fetcher = fetcher(loopback, ANY);
        for (int i = 0; i < 11; i++) {
            assertPageReadable(fetcher);
        }
        for (int i = 0; i < 11; i++) {
            assertThatThrownBy(() -> fetcher.fetch(uri("pinned.test", "/big"), "test"))
                    .isInstanceOf(PageTooLargeException.class);
        }
        assertPageReadable(fetcher);
    }

    private void assertPageReadable(PinnedPageFetcher fetcher) throws IOException {
        assertThat(fetcher.fetch(uri("pinned.test", "/page"), "test").status()).isEqualTo(200);
    }

    @Test
    @DisplayName("다른 주소로 넘기는 응답은 따라가지 않고 그대로 준다")
    void doesNotFollowRedirects() throws Exception {
        PageFetcher.FetchedPage page = fetcher(loopback, ANY).fetch(uri("pinned.test", "/moved"), "test");

        assertThat(page.status()).isEqualTo(302);
        assertThat(page.location()).isEqualTo("/page");
        assertThat(hits).hasValue(1);
    }

    @Test
    @DisplayName("넘기는 주소에 한글이 그대로 있으면 %XX 로 바꿔 준다")
    void encodesRawLocation() throws Exception {
        PageFetcher.FetchedPage page = fetcher(loopback, ANY).fetch(uri("pinned.test", "/moved-korean"), "test");

        assertThat(page.location()).isEqualTo("/%EC%B1%84%EC%9A%A9?q=%20");
    }

    @Test
    @DisplayName("TLS 인증서는 IP 가 아니라 원래 호스트 이름으로 확인한다")
    void verifiesOriginalHost(@TempDir Path directory) throws Exception {
        SSLContext tls = selfSigned(directory, "pinned.test");
        HttpsServer secure = HttpsServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        secure.setHttpsConfigurator(new HttpsConfigurator(tls));
        serve(secure, "/", exchange -> {
            exchange.sendResponseHeaders(200, -1);
            exchange.close();
        });
        secure.start();
        try {
            PinnedPageFetcher fetcher = new PinnedPageFetcher(loopback, ANY, tls, Duration.ofSeconds(5), 10);
            int port = secure.getAddress().getPort();

            assertThat(fetcher.fetch(URI.create("https://pinned.test:" + port + "/"), "test")
                            .status())
                    .isEqualTo(200);
            assertThatThrownBy(() -> fetcher.fetch(URI.create("https://other.test:" + port + "/"), "test"))
                    .isInstanceOf(IOException.class);
            assertThat(hits).hasValue(1);
        } finally {
            secure.stop(0);
        }
    }

    // 저장소에 키를 두지 않으려고 테스트 때 만든다.
    private static SSLContext selfSigned(Path directory, String host) throws Exception {
        Path store = directory.resolve("test.p12");
        char[] password = "test-only".toCharArray();
        Process keytool = new ProcessBuilder(
                        Path.of(System.getProperty("java.home"), "bin", "keytool")
                                .toString(),
                        "-genkeypair",
                        "-keyalg",
                        "EC",
                        "-alias",
                        "test",
                        "-dname",
                        "CN=" + host,
                        "-ext",
                        "SAN=dns:" + host,
                        "-validity",
                        "1",
                        "-storetype",
                        "PKCS12",
                        "-keystore",
                        store.toString(),
                        "-storepass",
                        new String(password))
                .redirectErrorStream(true)
                .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                .start();
        assertThat(keytool.waitFor()).isZero();
        KeyStore keys = KeyStore.getInstance("PKCS12");
        try (InputStream in = Files.newInputStream(store)) {
            keys.load(in, password);
        }
        KeyManagerFactory keyManagers = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
        keyManagers.init(keys, password);
        TrustManagerFactory trust = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        trust.init(keys);
        SSLContext context = SSLContext.getInstance("TLS");
        context.init(keyManagers.getKeyManagers(), trust.getTrustManagers(), null);
        return context;
    }
}
