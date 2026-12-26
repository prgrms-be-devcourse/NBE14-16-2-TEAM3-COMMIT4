package com.back.domain.document.service;

import com.back.global.exception.BusinessException;
import com.back.global.exception.ErrorCode;
import jakarta.annotation.PreDestroy;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.Charset;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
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
import org.apache.tika.io.TikaInputStream;
import org.apache.tika.metadata.Metadata;
import org.apache.tika.parser.AutoDetectParser;
import org.apache.tika.parser.ParseContext;
import org.springframework.stereotype.Component;
import org.springframework.util.FileSystemUtils;
import org.springframework.util.StringUtils;
import org.springframework.web.multipart.MultipartFile;

/** 올린 파일의 형식을 검사하고 글자를 뽑는다 (Apache Tika). */
@Slf4j
@Component
public class DocumentFileParser {

    /** 이보다 긴 글은 추출 실패로 본다. 너무 큰 글 때문에 DB 저장이 실패하는 것을 막는다. */
    static final int MAX_TEXT_LENGTH = 10_000_000;

    /** 태그가 깊게 겹친 큰 HTML 은 메모리를 다 쓸 수 있어서, 이보다 큰 HTML 은 글자를 뽑지 않는다. */
    static final long MAX_HTML_BYTES = 1024 * 1024;

    static final int THREADS = 2;
    /** 정상 파일은 하나에 1초쯤 걸려서 여러 명이 한꺼번에 올려도 기다리면 된다. 25개쯤을 넘으면 뒤쪽은 TIMEOUT 에 걸릴 수 있다. */
    static final int QUEUE_SIZE = 50;

    private static final Duration TIMEOUT = Duration.ofSeconds(20);

    /** 자식 프로세스의 자바 옵션. 힙을 묶어도 실제 메모리는 하나에 350MB 쯤까지 쓴다. */
    private static final List<String> EXTRACTOR_OPTIONS = List.of(
            "-Xmx256m",
            "-XX:+UseSerialGC",
            "-XX:TieredStopAtLevel=1", // 짧게 돌고 끝나므로 빨리 켜지는 쪽을 고른다
            "-XX:-UsePerfData", // 강제로 끝냈을 때 임시 폴더 밖에 남는 파일을 만들지 않는다
            "-XX:+ExitOnOutOfMemoryError");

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
     * <p>작은 파일도 일부러 꼬아 만들면 몇 분씩 걸리거나 메모리를 다 쓸 수 있어서, 파일마다 메모리 한도가 있는 별도 프로세스({@link
     * DocumentTextExtractor})에서 뽑고 제한 시간이 지나면 프로세스를 끝낸다. 동시에 도는 프로세스 수는 전용 스레드 수가 묶는다. 제한 시간에는
     * 대기열에서 기다린 시간도 들어간다.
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
            // 이미 돌던 추출은 parse() 가 자식 프로세스를 끝내서 스레드가 바로 비워진다.
            task.cancel(true);
            executor.remove(task);
        }
        return Optional.empty();
    }

    /** 돌던 자식 프로세스와 임시 폴더를 치울 때까지 잠깐 기다린다. */
    @PreDestroy
    void close() {
        executor.shutdownNow();
        try {
            if (!executor.awaitTermination(5, TimeUnit.SECONDS)) {
                log.warn("글자 추출이 아직 끝나지 않았습니다.");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /**
     * 전용 스레드에서 돈다. 자식 프로세스에 추출을 맡기고 결과가 나올 때까지 기다린다. 중단 신호를 받으면(제한 시간, 서버 종료) 자식을 바로 끝낸다.
     *
     * @return 뽑은 글자. 자식이 실패했으면 빈 글
     */
    private static String parse(String mimeType, MultipartFile file) throws IOException, InterruptedException {
        Path folder = Files.createTempDirectory("document-extract-");
        Process process = null;
        try {
            Path input = folder.resolve("input");
            Path output = folder.resolve("output");
            try (InputStream content = file.getInputStream()) {
                Files.copy(content, input);
            }
            process = startExtractor(folder, mimeType, input, output);
            // 성공한 자식은 output 을 만든 뒤 끝나지 않고 기다린다. 먼저 끝났으면 실패한 것이다.
            while (!process.waitFor(20, TimeUnit.MILLISECONDS)) {
                if (Files.exists(output)) {
                    return readResult(output);
                }
            }
            // 1: 자식을 제대로 켜지 못함(설정 문제), 2: 읽지 못하는 파일, 3: 자식의 메모리 부족, 137: 커널이 끝냄
            log.warn("글자 추출 프로세스가 실패했습니다. mimeType={}, 종료 번호={}", mimeType, process.exitValue());
            return "";
        } finally {
            // 자식이 살아 있을 때 먼저 지운다. 이때 서버가 죽어도 자식이 마저 지운다.
            FileSystemUtils.deleteRecursively(folder.toFile());
            if (process != null) {
                process.destroyForcibly().onExit().join();
                // 추출 중에 멈춘 자식이 그사이 만든 파일이 있으면 마저 지운다
                FileSystemUtils.deleteRecursively(folder.toFile());
            }
            if (Files.exists(folder)) {
                log.warn("글자 추출 임시 폴더를 지우지 못했습니다. folder={}", folder);
            }
        }
    }

    static Process startExtractor(Path folder, String mimeType, Path input, Path output) throws IOException {
        List<String> options = new ArrayList<>(EXTRACTOR_OPTIONS);
        // Tika 가 만드는 임시 파일도 이 폴더에 두어 함께 지운다
        options.addAll(List.of("-Djava.io.tmpdir=" + folder, "-cp", System.getProperty("java.class.path")));
        // 자식의 자바가 비정상 종료하며 남기는 기록에는 문서 내용이 섞일 수 있어서 이 폴더에 두고 함께 지운다
        options.add("-XX:ErrorFile=" + folder.resolve("hs_err.log"));
        // 배포용 jar(그대로든 --launcher 로 풀었든) 안의 클래스는 java 가 바로 찾지 못해서, 함께 든 스프링 부트 실행기로 연다
        if (ClassLoader.getSystemClassLoader()
                        .getResource("org/springframework/boot/loader/launch/PropertiesLauncher.class")
                != null) {
            options.add("-Dloader.main=" + DocumentTextExtractor.class.getName());
            options.add("org.springframework.boot.loader.launch.PropertiesLauncher");
        } else {
            options.add(DocumentTextExtractor.class.getName());
        }
        options.addAll(List.of(mimeType, input.toString(), output.toString()));

        // 클래스 경로가 길면 윈도우의 명령 길이 한도(32,767자)를 넘을 수 있어서 옵션을 파일로 넘긴다
        Path arguments = folder.resolve("arguments");
        Files.write(
                arguments,
                options.stream()
                        .map(option -> '"' + option.replace("\\", "\\\\") + '"')
                        .toList(),
                Charset.forName(System.getProperty("native.encoding")));
        ProcessBuilder builder = new ProcessBuilder(
                        Path.of(System.getProperty("java.home"), "bin", "java").toString(), "@" + arguments)
                .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                .redirectError(ProcessBuilder.Redirect.DISCARD);
        // DB 비밀번호 같은 환경 변수를 나쁜 파일을 읽는 프로세스에 넘기지 않는다
        builder.environment().clear();
        // 리눅스에서는 이것이 없으면 한글이 든 경로를 읽지 못한다. 맥과 윈도우의 자바는 경로를 읽을 때 이 값을 보지 않는다.
        builder.environment().put("LC_ALL", "C.UTF-8");
        return builder.start();
    }

    /** 나쁜 파일을 읽은 프로세스가 쓴 것이라 믿지 않는다. 보통 파일인지, 한도를 넘지 않는지 다시 본다. */
    static String readResult(Path output) throws IOException {
        BasicFileAttributes attributes =
                Files.readAttributes(output, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
        // UTF-8 은 글자 하나(char)가 3바이트까지다
        if (!attributes.isRegularFile() || attributes.size() > MAX_TEXT_LENGTH * 3L) {
            throw new IOException("추출 결과 파일이 이상합니다.");
        }
        String text = Files.readString(output);
        if (text.length() > MAX_TEXT_LENGTH) {
            throw new IOException("추출 결과가 너무 깁니다.");
        }
        return text;
    }

    /** 허용하는 형식 하나. detectedTypes 는 내용을 봤을 때 나와도 되는 형식이다. */
    private record Format(String mimeType, Set<String> detectedTypes) {}
}
