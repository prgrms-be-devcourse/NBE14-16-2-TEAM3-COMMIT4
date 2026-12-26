package com.back.domain.posting.crawl;

import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Predicate;
import javax.net.ssl.SSLContext;
import org.apache.hc.client5.http.DnsResolver;
import org.apache.hc.client5.http.classic.methods.HttpGet;
import org.apache.hc.client5.http.config.ConnectionConfig;
import org.apache.hc.client5.http.impl.classic.CloseableHttpClient;
import org.apache.hc.client5.http.impl.classic.HttpClients;
import org.apache.hc.client5.http.impl.io.PoolingHttpClientConnectionManagerBuilder;
import org.apache.hc.client5.http.ssl.DefaultClientTlsStrategy;
import org.apache.hc.core5.http.ClassicHttpResponse;
import org.apache.hc.core5.http.Header;
import org.apache.hc.core5.http.HttpEntity;
import org.apache.hc.core5.ssl.SSLContexts;
import org.apache.hc.core5.util.Timeout;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * 사용자가 넣은 주소를 읽는다. 접속할 때 묻는 이름 풀이에서 IP 를 검사하고 바로 그 IP 로 접속한다. 앞서 검사한 뒤에 DNS 답이 바뀌어도
 * 안쪽으로 나가지 않는다. TLS 인증서는 원래 호스트 이름으로 확인한다. 연결은 다시 쓰지 않고, 프록시 설정은 보지 않는다.
 *
 * <p>크기와 제한 시간은 {@link JdkPageFetcher} 와 같다. 넘겨 주는 주소는 따라가지 않는다.
 */
@Component
public class PinnedPageFetcher implements PageFetcher {

    private final Duration timeout;
    private final int maxBodySize;
    private final CloseableHttpClient client;

    @Autowired
    public PinnedPageFetcher(HostResolver resolver) {
        this(resolver, PublicAddress::isPublic, null, Duration.ofSeconds(10), 2 * 1024 * 1024);
    }

    /** @param tls 믿는 인증서를 바꿀 때만. null 이면 JVM 기본값 */
    PinnedPageFetcher(
            HostResolver resolver, Predicate<InetAddress> allowed, SSLContext tls, Duration timeout, int maxBodySize) {
        this.timeout = timeout;
        this.maxBodySize = maxBodySize;
        Timeout limit = Timeout.of(timeout);
        this.client = HttpClients.custom()
                .setConnectionManager(PoolingHttpClientConnectionManagerBuilder.create()
                        .setDnsResolver(checked(resolver, allowed))
                        .setTlsSocketStrategy(
                                new DefaultClientTlsStrategy(tls == null ? SSLContexts.createSystemDefault() : tls))
                        .setDefaultConnectionConfig(ConnectionConfig.custom()
                                .setConnectTimeout(limit)
                                .setSocketTimeout(limit)
                                .build())
                        .setMaxConnTotal(100)
                        .setMaxConnPerRoute(10)
                        .build())
                .setConnectionReuseStrategy((request, response, context) -> false)
                .disableRedirectHandling()
                .disableAutomaticRetries()
                .disableCookieManagement()
                .disableContentCompression()
                .disableAuthCaching()
                .build();
    }

    private static DnsResolver checked(HostResolver resolver, Predicate<InetAddress> allowed) {
        return new DnsResolver() {
            @Override
            public InetAddress[] resolve(String host) throws UnknownHostException {
                List<InetAddress> addresses = resolver.resolve(host);
                if (addresses.isEmpty() || !addresses.stream().allMatch(allowed)) {
                    throw new UnknownHostException("바깥 주소가 아님");
                }
                return addresses.toArray(InetAddress[]::new);
            }

            @Override
            public String resolveCanonicalHostname(String host) {
                return host;
            }
        };
    }

    @Override
    public FetchedPage fetch(URI uri, String userAgent) throws IOException {
        HttpGet request = new HttpGet(uri);
        request.setHeader("User-Agent", userAgent);
        // 소켓 제한 시간은 한 번 읽을 때만 재서, 전체 시간은 따로 끊는다.
        CompletableFuture<Void> deadline = CompletableFuture.runAsync(
                request::cancel, CompletableFuture.delayedExecutor(timeout.toMillis(), TimeUnit.MILLISECONDS));
        try {
            ClassicHttpResponse response = client.executeOpen(null, request, null);
            return new FetchedPage(
                    response.getCode(),
                    header(response, "Content-Type", ""),
                    ascii(header(response, "Location", null)),
                    body(response.getEntity()));
        } finally {
            deadline.cancel(false);
            // 다 읽지 못한 연결도 바로 끊고 자리를 돌려준다.
            request.cancel();
        }
    }

    private byte[] body(HttpEntity entity) throws IOException {
        if (entity == null) {
            return new byte[0];
        }
        InputStream content = entity.getContent();
        byte[] body = content.readNBytes(maxBodySize + 1);
        if (body.length > maxBodySize) {
            throw new PageTooLargeException(null);
        }
        return body;
    }

    // 머리글은 바이트 하나가 글자 하나로 읽힌다. 인코딩하지 않고 보낸 한글 바이트를 그대로 %XX 로 바꾼다.
    private static String ascii(String location) {
        if (location == null) {
            return null;
        }
        StringBuilder result = new StringBuilder();
        location.chars()
                .forEach(c -> result.append(c < 0x80 || c > 0xFF ? String.valueOf((char) c) : "%%%02X".formatted(c)));
        return result.toString();
    }

    private static String header(ClassicHttpResponse response, String name, String otherwise) {
        Header header = response.getFirstHeader(name);
        return header == null ? otherwise : header.getValue();
    }
}
