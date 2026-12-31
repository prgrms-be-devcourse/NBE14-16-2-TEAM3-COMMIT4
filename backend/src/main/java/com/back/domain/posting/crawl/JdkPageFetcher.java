package com.back.domain.posting.crawl;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpRequest.BodyPublishers;
import java.net.http.HttpResponse;
import java.net.http.HttpResponse.BodyHandlers;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Primary;
import org.springframework.stereotype.Component;

/** JDK 의 HttpClient 로 읽는다. 제한 시간은 본문을 다 받을 때까지이고, 크기가 넘으면 끊는다. */
// 수집기가 쓴다. 사용자가 넣은 주소는 PinnedPageFetcher 가 읽는다.
@Primary
@Component
public class JdkPageFetcher implements PageFetcher {

    private final Duration timeout;
    private final int maxBodySize;
    private final HttpClient client;

    @Autowired
    public JdkPageFetcher() {
        this(Duration.ofSeconds(10), 2 * 1024 * 1024);
    }

    JdkPageFetcher(Duration timeout, int maxBodySize) {
        this.timeout = timeout;
        this.maxBodySize = maxBodySize;
        this.client = HttpClient.newBuilder()
                .connectTimeout(timeout)
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
    }

    @Override
    public FetchedPage fetch(URI uri, String userAgent) throws IOException, InterruptedException {
        return send(HttpRequest.newBuilder(uri).header("User-Agent", userAgent).GET());
    }

    @Override
    public FetchedPage fetch(URI uri, String userAgent, Map<String, String> headers)
            throws IOException, InterruptedException {
        HttpRequest.Builder request =
                HttpRequest.newBuilder(uri).header("User-Agent", userAgent).GET();
        headers.forEach(request::header);
        return send(request);
    }

    @Override
    public FetchedPage post(URI uri, String userAgent, Map<String, String> headers, String json)
            throws IOException, InterruptedException {
        HttpRequest.Builder request = HttpRequest.newBuilder(uri)
                .header("User-Agent", userAgent)
                .header("Content-Type", "application/json")
                .POST(BodyPublishers.ofString(json));
        headers.forEach(request::header);
        return send(request);
    }

    private FetchedPage send(HttpRequest.Builder builder) throws IOException, InterruptedException {
        HttpRequest request = builder.build();
        CompletableFuture<HttpResponse<byte[]>> future =
                client.sendAsync(request, BodyHandlers.limiting(BodyHandlers.ofByteArray(), maxBodySize));
        try {
            HttpResponse<byte[]> response = future.get(timeout.toMillis(), TimeUnit.MILLISECONDS);
            return new FetchedPage(
                    response.statusCode(),
                    response.headers().firstValue("Content-Type").orElse(""),
                    response.headers().firstValue("Location").orElse(null),
                    response.body());
        } catch (TimeoutException e) {
            future.cancel(true);
            throw new IOException("제한 시간 초과", e);
        } catch (InterruptedException e) {
            // 부르는 쪽이 전체 시간을 넘겨 끊었다. 남은 요청도 취소한다.
            future.cancel(true);
            throw e;
        } catch (ExecutionException e) {
            // JDK 는 크기 초과를 따로 알려 주지 않아 메시지로 가른다.
            String message = e.getCause() == null ? null : e.getCause().getMessage();
            if (message != null && message.startsWith("body exceeds capacity")) {
                throw new PageTooLargeException(e.getCause());
            }
            throw new IOException("요청 실패", e.getCause());
        }
    }
}
