package com.back.domain.document.service;

import com.back.global.exception.BusinessException;
import com.back.global.exception.ErrorCode;
import jakarta.annotation.PreDestroy;
import java.io.IOException;
import java.io.InputStream;
import java.time.Duration;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import lombok.extern.slf4j.Slf4j;
import org.apache.tika.exception.TikaException;
import org.apache.tika.extractor.EmbeddedDocumentExtractor;
import org.apache.tika.io.TikaInputStream;
import org.apache.tika.metadata.Metadata;
import org.apache.tika.metadata.TikaCoreProperties;
import org.apache.tika.parser.AutoDetectParser;
import org.apache.tika.parser.ParseContext;
import org.apache.tika.sax.BodyContentHandler;
import org.apache.tika.sax.ContentHandlerDecorator;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import org.springframework.web.multipart.MultipartFile;
import org.xml.sax.Attributes;
import org.xml.sax.ContentHandler;
import org.xml.sax.SAXException;

/** 올린 파일의 형식을 검사하고 글자를 뽑는다 (Apache Tika). */
@Slf4j
@Component
public class DocumentFileParser {

    /** 이보다 긴 글은 추출 실패로 본다. 너무 큰 글 때문에 DB 저장이 실패하는 것을 막는다. */
    static final int MAX_TEXT_LENGTH = 10_000_000;

    /** 태그가 깊게 겹친 큰 HTML 은 메모리를 다 쓸 수 있어서, 이보다 큰 HTML 은 글자를 뽑지 않는다. */
    static final long MAX_HTML_BYTES = 1024 * 1024;

    static final int THREADS = 2;
    /** 정상 파일은 금방 끝나므로 여러 명이 한꺼번에 올려도 기다리면 된다. 기다리는 시간은 TIMEOUT 이 막는다. */
    static final int QUEUE_SIZE = 50;

    private static final Duration TIMEOUT = Duration.ofSeconds(20);

    private static final String DOCX = "application/vnd.openxmlformats-officedocument.wordprocessingml.document";
    private static final String PPTX = "application/vnd.openxmlformats-officedocument.presentationml.presentation";
    /** 암호가 걸린 docx, pptx 는 내용만으로 둘을 구분할 수 없어서 이 값으로 나온다. */
    private static final String PROTECTED_OOXML = "application/x-tika-ooxml-protected";

    private static final Format HTML =
            // 태그 조각만 있는 HTML 은 내용만 보면 그냥 글(text/plain)이다
            new Format("text/html", Set.of("text/html", "application/xhtml+xml", "text/plain"));

    private static final Map<String, Format> FORMATS = Map.of(
            "pdf", new Format("application/pdf", Set.of("application/pdf")),
            "doc", new Format("application/msword", Set.of("application/msword")),
            "docx", new Format(DOCX, Set.of(DOCX, PROTECTED_OOXML)),
            "ppt", new Format("application/vnd.ms-powerpoint", Set.of("application/vnd.ms-powerpoint")),
            "pptx", new Format(PPTX, Set.of(PPTX, PROTECTED_OOXML)),
            "html", HTML,
            "htm", HTML);

    private final AutoDetectParser parser = new AutoDetectParser();
    private final Duration timeout;
    // 데몬 스레드라서 추출이 돌고 있어도 서버 종료를 막지 않는다
    private final ThreadPoolExecutor executor = new ThreadPoolExecutor(
            THREADS,
            THREADS,
            0,
            TimeUnit.MILLISECONDS,
            new ArrayBlockingQueue<>(QUEUE_SIZE),
            Thread.ofPlatform().name("text-extract-", 0).daemon().factory());

    public DocumentFileParser() {
        this(TIMEOUT);
    }

    /** 테스트에서 제한 시간을 짧게 줄 때 쓴다. */
    DocumentFileParser(Duration timeout) {
        this.timeout = timeout;
    }

    /**
     * 확장자와 실제 내용이 모두 허용한 형식인지 보고, DB 에 저장할 mime type 을 돌려준다. 브라우저가 보낸 Content-Type 은 믿지 않는다.
     *
     * @throws BusinessException 허용하지 않는 형식이거나, 확장자와 내용이 다르거나, 메모리를 다 쓰게 만든 zip 이면 UNSUPPORTED_FILE_TYPE
     */
    public String detectMimeType(String fileName, InputStream content) throws IOException {
        String extension = StringUtils.getFilenameExtension(fileName);
        Format format = extension == null ? null : FORMATS.get(extension.toLowerCase(Locale.ROOT));
        if (format == null) {
            throw new BusinessException(ErrorCode.UNSUPPORTED_FILE_TYPE);
        }
        // 파일 이름을 넘기지 않아야 Tika 가 확장자에 기대지 않고 내용만 본다.
        try (TikaInputStream input = TikaInputStream.get(content)) {
            if (!ZipIndexGuard.isSafe(input)) {
                throw new BusinessException(ErrorCode.UNSUPPORTED_FILE_TYPE);
            }
            String detected = parser.getDetector()
                    .detect(input, new Metadata(), new ParseContext())
                    .getBaseType()
                    .toString();
            if (!format.detectedTypes().contains(detected)) {
                throw new BusinessException(ErrorCode.UNSUPPORTED_FILE_TYPE);
            }
        }
        return format.mimeType();
    }

    /**
     * 글자를 뽑는다. 글자가 없거나(스캔 PDF), 암호가 걸렸거나, 깨졌거나, 제한 시간 안에 끝나지 않으면 빈 값이다. 예외를 밖으로 던지지 않는다.
     *
     * <p>작은 파일도 일부러 꼬아 만들면 몇 분씩 걸릴 수 있어서, 요청 스레드가 아니라 수가 정해진 전용 스레드에서 돌리고 제한 시간까지만
     * 기다린다. 이 시간에는 대기열에서 기다린 시간도 들어간다.
     */
    public Optional<String> extractText(String mimeType, MultipartFile file) {
        if (HTML.mimeType().equals(mimeType) && file.getSize() > MAX_HTML_BYTES) {
            log.warn("HTML 이 너무 커서 글자를 뽑지 않습니다. size={}", file.getSize());
            return Optional.empty();
        }
        FutureTask<String> task = new FutureTask<>(() -> parse(mimeType, file));
        try {
            executor.execute(task);
            // 공백이나 기호만 나왔으면 글자를 못 뽑은 것으로 본다
            return Optional.of(task.get(timeout.toMillis(), TimeUnit.MILLISECONDS))
                    .filter(text -> text.codePoints().anyMatch(Character::isLetterOrDigit));
        } catch (RejectedExecutionException e) {
            log.warn("글자 추출 대기열이 가득 찼습니다. mimeType={}", mimeType);
        } catch (TimeoutException e) {
            log.warn("글자 추출이 제한 시간을 넘었습니다. mimeType={}, size={}", mimeType, file.getSize());
        } catch (ExecutionException e) {
            // 메시지에 문서 내용이 섞일 수 있어 예외 종류만 남긴다
            log.warn(
                    "파일에서 글자를 뽑지 못했습니다. mimeType={}, 원인={}",
                    mimeType,
                    e.getCause().getClass().getName());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } finally {
            // 끝난 작업에는 아무 일도 하지 않는다. 아직이면 멈추라고 알리고, 대기열에 있으면 자리를 비운다.
            // 이미 돌던 추출은 바로 멈추지 않을 수 있지만(StopWhenInterrupted 참고) 스레드 수가 정해져 있어 더 늘어나지 않는다.
            task.cancel(true);
            executor.remove(task);
        }
        return Optional.empty();
    }

    @PreDestroy
    void close() {
        executor.shutdownNow();
    }

    /** 전용 스레드에서 돈다. 요청이 먼저 끝나도 되도록 파일을 여기서 직접 열고 닫는다. */
    private String parse(String mimeType, MultipartFile file) throws IOException, SAXException, TikaException {
        Metadata metadata = new Metadata();
        metadata.set(TikaCoreProperties.CONTENT_TYPE_USER_OVERRIDE, mimeType);
        ParseContext context = new ParseContext();
        context.set(EmbeddedDocumentExtractor.class, new SkipEmbedded());
        // 한도를 정하지 않으면 Tika 는 10만 자에서 멈춘다. 한도를 넘으면 예외가 나서 추출 실패가 된다.
        BodyContentHandler handler = new BodyContentHandler(MAX_TEXT_LENGTH);
        try (InputStream content = file.getInputStream();
                TikaInputStream input = TikaInputStream.get(content)) {
            parser.parse(input, new StopWhenInterrupted(handler), metadata, context);
        }
        return handler.toString().strip();
    }

    /** 허용하는 형식 하나. detectedTypes 는 내용을 봤을 때 나와도 되는 형식이다. */
    private record Format(String mimeType, Set<String> detectedTypes) {}

    /** 제한 시간이 지나 중단 신호를 받으면 멈춘다. Tika 는 이 신호를 스스로 보지 않아서, 쪽이나 문단을 넘길 때마다 확인한다. */
    private static class StopWhenInterrupted extends ContentHandlerDecorator {

        StopWhenInterrupted(ContentHandler handler) {
            super(handler);
        }

        @Override
        public void startElement(String uri, String localName, String name, Attributes attributes) throws SAXException {
            if (Thread.currentThread().isInterrupted()) {
                throw new SAXException("글자 추출 중단");
            }
            super.startElement(uri, localName, name, attributes);
        }
    }

    /** 문서 안에 든 그림과 첨부 파일은 읽지 않는다. 읽으면 그림 파일 이름이 뽑은 글자에 섞인다. */
    private static class SkipEmbedded implements EmbeddedDocumentExtractor {

        @Override
        public boolean shouldParseEmbedded(Metadata metadata, ParseContext context) {
            return false;
        }

        @Override
        public void parseEmbedded(
                TikaInputStream input,
                ContentHandler handler,
                Metadata metadata,
                ParseContext context,
                boolean outputHtml) {}
    }
}
