package com.back.domain.posting.crawl;

import com.back.domain.posting.crawl.CrawlException.Reason;
import com.back.global.exception.BusinessException;
import com.back.global.exception.ErrorCode;
import java.net.URI;
import java.time.Duration;
import java.util.Locale;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * 사용자가 넣은 주소의 페이지를 읽는다. 수집과 같은 robots.txt, 요청 간격, 크기 규칙을 지키고, 요청마다 바깥 주소인지 본다. 읽은 글은
 * 돌려줄 뿐이고 주소와 글은 로그에 남기지 않는다.
 *
 * <p>실패는 {@link BusinessException} 의 POSTING_NOT_FOUND(열리지 않거나 공고가 아님, 전체 시간을 넘김)와 POSTING_UNREADABLE(열리지만 읽지 못함)로
 * 알린다.
 */
@Slf4j
@Component
public class PostingPageReader {

    private static final String BLOCKED_MESSAGE = "이 주소는 읽지 못했어요. 회사 채용 페이지 링크를 넣어 주세요.";
    private static final String TIMEOUT_MESSAGE = "지금은 읽는 데 오래 걸려요. 잠시 뒤에 다시 해 주세요.";

    private final PageFetcher fetcher;
    private final RequestThrottle throttle;
    private final PublicAddress publicAddress;
    private final CrawlProperties properties;
    private final ImportPolicy policy;
    private final Duration timeout;

    @Autowired
    public PostingPageReader(
            PinnedPageFetcher fetcher,
            RequestThrottle throttle,
            HostResolver resolver,
            CrawlProperties properties,
            ImportPolicy policy) {
        // robots.txt, 넘김, 간격 대기를 모두 합한 시간
        this(fetcher, throttle, resolver, properties, policy, Duration.ofSeconds(20));
    }

    PostingPageReader(
            PageFetcher fetcher,
            RequestThrottle throttle,
            HostResolver resolver,
            CrawlProperties properties,
            ImportPolicy policy,
            Duration timeout) {
        this.fetcher = fetcher;
        this.throttle = throttle;
        this.publicAddress = new PublicAddress(resolver);
        this.properties = properties;
        this.policy = policy;
        this.timeout = timeout;
    }

    public ReadPosting read(URI uri) {
        if (properties.contact().isBlank()) {
            log.warn("연락처(app.crawl.contact)가 없어 공고를 가져오지 않음");
            throw new BusinessException(ErrorCode.POSTING_UNREADABLE);
        }
        CrawlSession session = CrawlSession.forUserUrl(fetcher, throttle, this::allows, properties.contact());
        // 파싱도 전체 시간 안에서 한다. 남이 준 값 때문에 나는 예외도 같은 곳에서 받는다.
        FutureTask<ReadPosting> task = new FutureTask<>(() -> parse(session.get(uri)));
        Thread.ofVirtual().name("posting-import").start(task);
        try {
            return task.get(timeout.toMillis(), TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            task.cancel(true);
            throw new BusinessException(ErrorCode.POSTING_NOT_FOUND, TIMEOUT_MESSAGE);
        } catch (InterruptedException e) {
            task.cancel(true);
            Thread.currentThread().interrupt();
            throw new BusinessException(ErrorCode.POSTING_NOT_FOUND);
        } catch (ExecutionException e) {
            // 안내 문구가 따로 있는 것은 그대로 던진다.
            if (e.getCause() instanceof BusinessException known) {
                throw known;
            }
            throw new BusinessException(errorOf(e.getCause()));
        }
    }

    // 넘김과 robots.txt 를 포함한 모든 요청 앞에서 부른다.
    private boolean allows(URI uri) {
        if (uri.getHost() != null && !policy.allowsHost(uri.getHost())) {
            throw new BusinessException(ErrorCode.POSTING_UNREADABLE, BLOCKED_MESSAGE);
        }
        return publicAddress.allows(uri);
    }

    private ReadPosting parse(Page page) {
        if (!page.contentType().toLowerCase(Locale.ROOT).contains("html")) {
            throw new BusinessException(ErrorCode.POSTING_UNREADABLE);
        }
        PageContent content = PostingPageParser.parse(page.html());
        if (content.title() == null) {
            throw new BusinessException(ErrorCode.POSTING_UNREADABLE);
        }
        if (!policy.isJobPosting(content)) {
            throw new BusinessException(ErrorCode.POSTING_NOT_FOUND);
        }
        return new ReadPosting(page.uri(), content);
    }

    private static ErrorCode errorOf(Throwable cause) {
        if (cause instanceof CrawlException e) {
            boolean closed = e.reason() != Reason.REQUEST || e.status() == 401 || e.isTooLarge();
            return closed ? ErrorCode.POSTING_UNREADABLE : ErrorCode.POSTING_NOT_FOUND;
        }
        // 이상한 Location 처럼 남이 준 값 때문에 나는 예외도 여기로 온다. 메시지에는 주소가 섞일 수 있어 종류만 남긴다.
        log.warn("공고 페이지를 읽지 못함 error={}", cause.getClass().getName());
        return ErrorCode.POSTING_NOT_FOUND;
    }
}
