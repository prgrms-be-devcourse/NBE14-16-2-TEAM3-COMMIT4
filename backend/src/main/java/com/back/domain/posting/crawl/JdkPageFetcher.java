package com.back.domain.posting.crawl;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpResponse.BodyHandlers;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.springframework.stereotype.Component;

/** JDK 의 HttpClient 로 읽는다. 제한 시간은 본문을 다 받을 때까지이고, 크기가 넘으면 끊는다. */
@Component
public class JdkPageFetcher implements PageFetcher {

    private final CrawlProperties properties;
    private final HttpClient client;

    public JdkPageFetcher(CrawlProperties properties) {
        this.properties = properties;
        this.client = HttpClient.newBuilder()
                .connectTimeout(properties.timeout())
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
    }

    @Override
    public FetchedPage fetch(URI uri, String userAgent) throws IOException, InterruptedException {
        HttpRequest request = HttpRequest.newBuilder(uri)
                .header("User-Agent", userAgent)
                .GET()
                .build();
        CompletableFuture<HttpResponse<byte[]>> future = client.sendAsync(
                request,
                BodyHandlers.limiting(
                        BodyHandlers.ofByteArray(), properties.maxBodySize().toBytes()));
        try {
            HttpResponse<byte[]> response = future.get(properties.timeout().toMillis(), TimeUnit.MILLISECONDS);
            return new FetchedPage(
                    response.statusCode(),
                    response.headers().firstValue("Content-Type").orElse(""),
                    response.headers().firstValue("Location").orElse(null),
                    response.body());
        } catch (TimeoutException e) {
            future.cancel(true);
            throw new IOException("제한 시간 초과", e);
        } catch (ExecutionException e) {
            throw new IOException("요청 실패", e.getCause());
        }
    }
}
