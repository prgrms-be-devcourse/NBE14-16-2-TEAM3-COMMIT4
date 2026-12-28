package com.back.domain.document.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import com.back.domain.document.support.TestFiles;
import com.back.global.exception.BusinessException;
import com.back.global.exception.ErrorCode;
import com.sun.management.ThreadMXBean;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.lang.management.ManagementFactory;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.multipart.MultipartFile;

class DocumentFileParserTest {

    private static final String DOCX = "application/vnd.openxmlformats-officedocument.wordprocessingml.document";

    private static final String PPTX = "application/vnd.openxmlformats-officedocument.presentationml.presentation";

    private final DocumentFileParser parser = new DocumentFileParser();

    @AfterEach
    void tearDown() {
        parser.close();
    }

    static Stream<Arguments> supportedFiles() throws Exception {
        return Stream.of(
                Arguments.of("a.pdf", TestFiles.pdf(), "application/pdf"),
                Arguments.of("a.doc", TestFiles.doc(), "application/msword"),
                Arguments.of(
                        "a.docx",
                        TestFiles.docx(),
                        "application/vnd.openxmlformats-officedocument.wordprocessingml.document"),
                Arguments.of("a.html", TestFiles.html(TestFiles.TEXT), "text/html"),
                Arguments.of("a.ppt", TestFiles.ppt(), "application/vnd.ms-powerpoint"),
                Arguments.of(
                        "a.PPTX",
                        TestFiles.pptx(),
                        "application/vnd.openxmlformats-officedocument.presentationml.presentation"));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("supportedFiles")
    @DisplayName("허용한 형식에서 글자를 뽑는다")
    void supported(String fileName, byte[] content, String mimeType) throws Exception {
        assertThat(detect(fileName, content)).isEqualTo(mimeType);
        assertThat(extract(mimeType, content))
                .hasValueSatisfying(text -> assertThat(text).contains(TestFiles.TEXT));
    }

    @Test
    @DisplayName("한글도 깨지지 않게 뽑는다 (docx, UTF-8 HTML, EUC-KR HTML)")
    void korean() throws Exception {
        String korean = "안녕하세요. 백엔드 개발자를 꿈꾸는 가상의 지원자입니다.";
        byte[] eucKr = ("<html><head><meta charset=\"euc-kr\"></head><body>" + korean + "</body></html>")
                .getBytes(Charset.forName("EUC-KR"));

        assertThat(extract(detect("a.docx", TestFiles.docx()), TestFiles.docx()).orElseThrow())
                .contains("샘플 문서");
        assertThat(extract("text/html", TestFiles.html(korean))).contains(korean);
        assertThat(extract("text/html", eucKr)).contains(korean);
    }

    @Test
    @DisplayName("태그 조각만 있는 HTML 도 HTML 로 읽는다")
    void htmlFragment() throws Exception {
        byte[] content = "<p>first</p><p>second</p>".getBytes(StandardCharsets.UTF_8);

        assertThat(detect("a.html", content)).isEqualTo("text/html");
        assertThat(extract("text/html", content).orElseThrow())
                .contains("first", "second")
                .doesNotContain("<p>");
    }

    static Stream<Arguments> unreadableFiles() throws Exception {
        return Stream.of(
                Arguments.of("글자 없는 PDF", "a.pdf", TestFiles.blankPdf()),
                Arguments.of("암호 걸린 PDF", "a.pdf", TestFiles.encryptedPdf()),
                Arguments.of("깨진 PDF", "a.pdf", TestFiles.brokenPdf()),
                Arguments.of("암호 걸린 docx", "a.docx", TestFiles.encryptedDocx()),
                Arguments.of("공백만 있는 HTML", "a.html", TestFiles.html(" \n&nbsp; ")));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("unreadableFiles")
    @DisplayName("형식은 맞지만 글자를 뽑지 못하면 예외 없이 빈 값을 준다")
    void unreadable(String description, String fileName, byte[] content) throws Exception {
        assertThat(extract(detect(fileName, content), content)).isEmpty();
    }

    static Stream<Arguments> unsupportedFiles() throws Exception {
        return Stream.of(
                Arguments.of("허용하지 않는 확장자", "a.txt", "text".getBytes(StandardCharsets.UTF_8)),
                Arguments.of("확장자 없음", "pdf", TestFiles.pdf()),
                Arguments.of("확장자만 pdf 인 글", "a.pdf", "text".getBytes(StandardCharsets.UTF_8)),
                Arguments.of("확장자만 pdf 인 docx", "a.pdf", TestFiles.docx()),
                Arguments.of("확장자만 docx 인 zip", "a.docx", TestFiles.zip("a.txt", "text")),
                Arguments.of("확장자만 html 인 pdf", "a.html", TestFiles.pdf()));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("unsupportedFiles")
    @DisplayName("확장자나 내용이 허용한 형식이 아니면 UNSUPPORTED_FILE_TYPE")
    void unsupported(String description, String fileName, byte[] content) {
        assertUnsupported(fileName, content);
    }

    /** 기대하는 글은 서버 안에서 바로 뽑던 때(CM4-84 전)의 결과를 그대로 적은 것이다. */
    static Stream<Arguments> extractedTexts() throws Exception {
        return Stream.of(
                Arguments.of("pdf", "application/pdf", TestFiles.pdf(), "Sample document"),
                Arguments.of("doc", "application/msword", TestFiles.doc(), "Sample document 샘플 문서 글자"),
                Arguments.of("docx", DOCX, TestFiles.docx(), "Sample document 샘플 문서"),
                Arguments.of("ppt", "application/vnd.ms-powerpoint", TestFiles.ppt(), "Sample document"),
                Arguments.of("pptx", PPTX, TestFiles.pptx(), "Sample document"),
                Arguments.of(
                        "html",
                        "text/html",
                        TestFiles.html("<h1>이력서</h1><p>한글 문장 😀</p><ul><li>하나</li><li>둘</li></ul>"),
                        "이력서\n한글 문장 😀\n\t하나\n\t둘"),
                Arguments.of(
                        "EUC-KR html",
                        "text/html",
                        "<html><head><meta charset=\"euc-kr\"></head><body>한글 이력서</body></html>"
                                .getBytes(Charset.forName("EUC-KR")),
                        "한글 이력서"));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("extractedTexts")
    @DisplayName("정상 파일에서 뽑은 글은 띄어쓰기와 줄바꿈까지 정해진 것과 같다")
    void exactText(String description, String mimeType, byte[] content, String expected) {
        assertThat(extract(mimeType, content)).contains(expected);
    }

    @Test
    @DisplayName("10만 자가 넘는 문서도 끝까지 뽑는다")
    void longText() {
        String text = "a".repeat(150_000) + "END";

        assertThat(extract("text/html", TestFiles.html(text))).contains(text);
    }

    @Test
    @DisplayName("1,000만 자까지 뽑고, 넘으면 추출 실패로 본다")
    void tooLongText() throws Exception {
        int max = DocumentFileParser.MAX_TEXT_LENGTH;

        // 문단 끝에 줄바꿈이 붙어서 한도보다 조금 적게 넣는다
        assertThat(extract(DOCX, TestFiles.docxOfLength(max - 10)))
                .hasValueSatisfying(text -> assertThat(text).hasSize(max - 10));
        assertThat(extract(DOCX, TestFiles.docxOfLength(max + 1))).isEmpty();
    }

    @Test
    @DisplayName("1MB 까지의 HTML 만 글자를 뽑고, 넘으면 추출 실패로 본다")
    void largeHtml() {
        int max = (int) DocumentFileParser.MAX_HTML_BYTES;

        assertThat(extract("text/html", TestFiles.htmlOfSize(max))).contains(TestFiles.TEXT);
        assertThat(extract("text/html", TestFiles.htmlOfSize(max + 1))).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"<div>", "<b><p>", "<table><tr><td>", "<a><b><i><p>"})
    @DisplayName("1MB 안에서 태그를 끝까지 겹쳐도 예외가 밖으로 나가지 않고, 다음 파일은 정상으로 읽는다")
    void deeplyNestedHtml(String tags) {
        int max = (int) DocumentFileParser.MAX_HTML_BYTES;
        byte[] content = (tags.repeat((max - 10) / tags.length()) + "end").getBytes(StandardCharsets.UTF_8);

        assertThatCode(() -> extract("text/html", content)).doesNotThrowAnyException();
        assertThat(extract("text/html", TestFiles.html("next"))).contains("next");
    }

    @Test
    @DisplayName("문서 안에 든 그림의 파일 이름은 뽑은 글자에 섞이지 않는다")
    void embeddedImage() throws Exception {
        assertThat(extract(DOCX, TestFiles.docxWithImage())).contains(TestFiles.TEXT);
    }

    @Test
    @DisplayName("태그를 끝까지 겹친 1MB HTML 을 한꺼번에 여러 개 읽어도 메모리가 부족하지 않다")
    void concurrentNestedHtml() throws Exception {
        String tags = "<b><p>";
        int max = (int) DocumentFileParser.MAX_HTML_BYTES;
        byte[] content = (tags.repeat((max - 10) / tags.length()) + "end").getBytes(StandardCharsets.UTF_8);

        // 메모리가 부족하면 추출 실패(빈 값)가 된다
        assertThat(extractTogether("text/html", content, 6))
                .allSatisfy(text -> assertThat(text).contains("end"));
    }

    @Test
    @DisplayName("정상 PDF 는 여러 명이 한꺼번에 올려도 모두 글자를 뽑는다")
    void concurrentNormalFiles() throws Exception {
        // 파일마다 프로세스를 켜서 1초쯤 걸리고 2개씩 돈다. 느린 컴퓨터에서도 20초 안에 끝날 만큼만 올린다.
        assertThat(extractTogether("application/pdf", TestFiles.pdf(), 8))
                .allSatisfy(text -> assertThat(text).contains(TestFiles.TEXT));
        // 20초 안에 끝낼 수 있는 25개쯤은 대기열이 차서 거절되면 안 된다
        assertThat(DocumentFileParser.QUEUE_SIZE).isGreaterThanOrEqualTo(25);
    }

    private List<Optional<String>> extractTogether(String mimeType, byte[] content, int count) throws Exception {
        CyclicBarrier start = new CyclicBarrier(count);
        Callable<Optional<String>> call = () -> {
            start.await();
            return extract(mimeType, content);
        };
        List<Optional<String>> results = new ArrayList<>();
        try (ExecutorService callers = Executors.newCachedThreadPool()) {
            for (Future<Optional<String>> future : callers.invokeAll(Collections.nCopies(count, call))) {
                results.add(future.get());
            }
        }
        return results;
    }

    // ---------- 압축을 풀면 아주 커지는 docx, pptx ----------

    static Stream<Arguments> inflatedIndexes() throws Exception {
        return Stream.of(
                Arguments.of("a.docx", TestFiles.docx(), "[Content_Types].xml"),
                Arguments.of("a.pptx", TestFiles.pptx(), "[Content_Types].xml"),
                Arguments.of("a.docx", TestFiles.docx(), "_rels/.rels"),
                Arguments.of("a.pptx", TestFiles.pptx(), "ppt/_rels/presentation.xml.rels"),
                Arguments.of("a.docx", TestFiles.docx(), "mimetype"),
                Arguments.of("a.docx", TestFiles.docxWithProperties("docProps/core.xml"), "docProps/core.xml"),
                Arguments.of("a.docx", TestFiles.docxWithProperties("word/other.xml"), "word/other.xml"));
    }

    @ParameterizedTest(name = "{0} 의 {2}")
    @MethodSource("inflatedIndexes")
    @DisplayName("통째로 메모리에 올리는 목록이 1MB 를 넘는 docx, pptx 는 거절한다")
    void inflatedIndex(String fileName, byte[] content, String entryName) throws Exception {
        assertThat(detect(fileName, content)).isNotNull();

        assertUnsupported(fileName, TestFiles.inflateEntry(content, entryName, 2));
    }

    @Test
    @DisplayName("압축을 풀면 목록이 1GB 가 되는 1MB docx 도 메모리를 다 쓰지 않고 거절한다")
    void inflatedIndexOf1Gb() throws Exception {
        byte[] content = TestFiles.inflateEntry(TestFiles.docx(), "[Content_Types].xml", 1000);
        assertThat(content.length).isLessThan(2 * 1024 * 1024);

        assertUnsupported("a.docx", content);
    }

    @Test
    @DisplayName("목록 하나하나는 작아도 모두 합쳐 10MB 를 넘으면 거절한다")
    void inflatedIndexesInTotal() throws Exception {
        String rels = "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">"
                + " ".repeat(1_000_000) + "</Relationships>";

        assertThat(detect("a.pptx", TestFiles.pptxWithSlides(10, rels))).isEqualTo(PPTX);
        assertUnsupported("a.pptx", TestFiles.pptxWithSlides(11, rels));
    }

    @Test
    @DisplayName("슬라이드가 많은 pptx 와 본문이 큰 docx 는 그대로 받는다")
    void largeNormalOffice() throws Exception {
        String rels = "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">"
                + "<!-- 링크가 많은 슬라이드 -->".repeat(100) + "</Relationships>";
        byte[] pptx = TestFiles.pptxWithSlides(400, rels);
        byte[] docx = TestFiles.inflateEntry(TestFiles.docx(), "word/document.xml", 20);

        assertThat(extract(detect("a.pptx", pptx), pptx).orElseThrow()).contains(TestFiles.TEXT);
        assertThat(extract(detect("a.docx", docx), docx).orElseThrow()).contains(TestFiles.TEXT);
    }

    @Test
    @DisplayName("끝이 잘려 목록을 볼 수 없는 docx 는 거절한다")
    void truncatedDocx() throws Exception {
        byte[] docx = TestFiles.docx();

        assertUnsupported("a.docx", Arrays.copyOf(docx, docx.length - 60));
    }

    private void assertUnsupported(String fileName, byte[] content) {
        assertThatThrownBy(() -> detect(fileName, content))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.UNSUPPORTED_FILE_TYPE));
    }

    // ---------- 시간 제한 ----------

    static Stream<Arguments> badPdfs() throws Exception {
        return Stream.of(
                Arguments.of("내용 하나를 200쪽이 함께 쓴다", TestFiles.slowPdf(200)),
                Arguments.of("한 쪽에서 그림틀을 150번 그린다", TestFiles.formPdf()),
                Arguments.of("글꼴의 글자표를 끝없이 다시 쓴다", TestFiles.fontMapPdf()),
                Arguments.of("글자를 300만 개 그린다", TestFiles.manyGlyphsPdf()));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("badPdfs")
    @DisplayName("나쁜 PDF 2개를 동시에 올려도 제한 시간 뒤 스레드가 비고, 다음 정상 문서는 글자를 뽑는다")
    void badPdf(String description, byte[] content) throws Exception {
        assertThat(content.length).isLessThan(100_000);
        Duration timeout = Duration.ofSeconds(2);
        DocumentFileParser shortParser = new DocumentFileParser(timeout);

        try (ExecutorService callers = Executors.newCachedThreadPool()) {
            // 글자가 많은 PDF 는 제한 시간보다 먼저 메모리 한도에 걸려 끝날 수도 있다
            assertThat(callAll(callers, shortParser, file(content), DocumentFileParser.THREADS))
                    .allMatch(waited -> waited.compareTo(timeout.multipliedBy(3)) < 0);
            assertThreadsBecomeFree(shortParser);

            // 같은 parser 로 바로 다음 정상 문서를 뽑는다. 느린 컴퓨터에서는 짧은 제한 시간을 넘길 수 있어 몇 번 더 해 본다.
            Optional<String> next = Optional.empty();
            for (int i = 0; i < 5 && next.isEmpty(); i++) {
                next = shortParser.extractText("application/pdf", file(TestFiles.pdf()));
            }
            assertThat(next).contains(TestFiles.TEXT);
        } finally {
            shortParser.close();
        }
    }

    @Test
    @DisplayName("글자를 아주 많이 그리는 PDF 를 읽어도 서버의 메모리는 쓰지 않는다")
    void manyGlyphs() throws Exception {
        ThreadMXBean threads = (ThreadMXBean) ManagementFactory.getThreadMXBean();
        byte[] content = TestFiles.manyGlyphsPdf();
        long before = threads.getTotalThreadAllocatedBytes();

        assertThat(extractTogether("application/pdf", content, 2)).containsOnly(Optional.empty());

        // 서버 안에서 읽으면 하나에 500MB 를 넘게 쓴다
        assertThat(threads.getTotalThreadAllocatedBytes() - before).isLessThan(100L * 1024 * 1024);
    }

    @Test
    @DisabledOnOs(value = OS.WINDOWS, disabledReason = "윈도우에서는 자바가 다른 프로세스의 인자를 알려 주지 않는다")
    @DisplayName("제한 시간이 지나거나 서버가 꺼지면 추출 프로세스와 임시 폴더가 남지 않는다")
    void cleanUp() throws Exception {
        for (boolean shutdown : new boolean[] {false, true}) {
            DocumentFileParser current = new DocumentFileParser(Duration.ofSeconds(shutdown ? 20 : 2));
            try (ExecutorService callers = Executors.newCachedThreadPool()) {
                Future<Optional<String>> result =
                        callers.submit(() -> current.extractText("application/pdf", file(TestFiles.formPdf())));
                ProcessHandle extractor = await().until(DocumentFileParserTest::extractor, Optional::isPresent)
                        .orElseThrow();
                Path folder = extractorFolder(extractor).orElseThrow();
                assertThat(folder).exists();

                if (shutdown) {
                    current.close();
                }

                assertThat(result.get()).isEmpty();
                assertThreadsBecomeFree(current);
                assertThat(extractor.isAlive()).isFalse();
                assertThat(folder).doesNotExist();
            } finally {
                current.close();
            }
        }
    }

    @Test
    @DisabledOnOs(value = OS.WINDOWS, disabledReason = "윈도우에서는 자바가 다른 프로세스의 인자를 알려 주지 않는다")
    @DisplayName("정상 파일의 글자를 뽑은 뒤에도 추출 프로세스와 임시 폴더가 남지 않는다")
    void cleanUpAfterSuccess() throws Exception {
        try (ExecutorService callers = Executors.newCachedThreadPool()) {
            Future<Optional<String>> result = callers.submit(() -> extract("application/pdf", TestFiles.pdf()));
            ProcessHandle extractor = await().until(DocumentFileParserTest::extractor, Optional::isPresent)
                    .orElseThrow();
            Path folder = extractorFolder(extractor).orElseThrow();

            assertThat(result.get()).contains(TestFiles.TEXT);
            assertThat(extractor.isAlive()).isFalse();
            assertThat(folder).doesNotExist();
        }
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"추출하는 중", "결과를 쓰는 중", "결과를 쓴 직후"})
    @DisplayName("서버와 연결이 끊기면 추출 프로세스가 임시 폴더를 지우고 끝난다")
    void serverGone(String moment, @TempDir Path parent) throws Exception {
        boolean extracting = moment.equals("추출하는 중");
        Path folder = Files.createDirectory(parent.resolve("work"));
        Path input = folder.resolve("input");
        Path output = folder.resolve("output");
        // 글이 길어야 쓰는 도중에 끊을 수 있다
        Files.write(input, extracting ? TestFiles.formPdf() : TestFiles.html("가".repeat(9_000_000)));
        if (moment.equals("결과를 쓰는 중")) {
            // 폴더를 지우는 데 시간이 걸리게 해서, 다 쓴 쪽이 지우는 도중에 프로세스를 끝내 버리는지 본다
            for (int i = 0; i < 5_000; i++) {
                Files.createFile(folder.resolve("other" + i));
            }
        }
        Process process =
                DocumentFileParser.startExtractor(folder, extracting ? "application/pdf" : "text/html", input, output);
        try {
            switch (moment) {
                case "추출하는 중" ->
                    assertThat(process.waitFor(1, TimeUnit.SECONDS)).isFalse();
                case "결과를 쓰는 중" -> {
                    // 쓰는 순간을 놓치지 않게 쉬지 않고 보되, 추출이 멈추면 실패로 끝낸다
                    long started = System.nanoTime();
                    while (process.isAlive()
                            && isEmptyOrMissing(folder.resolve("output.writing"))
                            && isEmptyOrMissing(output)) {
                        assertThat(System.nanoTime() - started)
                                .as("추출 프로세스가 30초 안에 결과를 쓰기 시작하지 않았다")
                                .isLessThan(TimeUnit.SECONDS.toNanos(30));
                        Thread.onSpinWait();
                    }
                }
                default -> {
                    await().until(() -> Files.exists(output) || !process.isAlive());
                    // 서버가 읽고 정리할 때까지 스스로 끝나지 않는다
                    assertThat(process.waitFor(500, TimeUnit.MILLISECONDS)).isFalse();
                }
            }

            process.getOutputStream().close(); // 서버가 죽으면 이 연결이 끊긴다

            assertThat(process.waitFor(10, TimeUnit.SECONDS)).isTrue();
            assertThat(folder).doesNotExist();
        } finally {
            process.destroyForcibly().onExit().join();
        }
    }

    private static boolean isEmptyOrMissing(Path file) {
        return file.toFile().length() == 0;
    }

    @Test
    @DisplayName("추출 프로세스를 켜지 못해도 예외를 던지지 않고 추출 실패로 본다")
    void extractorNotStarted() {
        String javaHome = System.getProperty("java.home");
        System.setProperty("java.home", "/no-such-java");
        try {
            assertThat(extract("text/html", TestFiles.html("text"))).isEmpty();
        } finally {
            System.setProperty("java.home", javaHome);
        }
        assertThat(extract("text/html", TestFiles.html("text"))).contains("text");
    }

    @Test
    @DisplayName("추출 프로세스가 쓴 결과도 길이와 파일 종류를 다시 확인한다")
    void untrustedResult(@TempDir Path folder) throws Exception {
        Path output = folder.resolve("output");
        assertThatThrownBy(() -> DocumentFileParser.readResult(output)).isInstanceOf(IOException.class);

        Files.writeString(output, "a".repeat(DocumentFileParser.MAX_TEXT_LENGTH));
        assertThat(DocumentFileParser.readResult(output)).hasSize(DocumentFileParser.MAX_TEXT_LENGTH);

        Files.writeString(output, "a", StandardOpenOption.APPEND);
        assertThatThrownBy(() -> DocumentFileParser.readResult(output)).isInstanceOf(IOException.class);

        Files.write(output, new byte[DocumentFileParser.MAX_TEXT_LENGTH * 3 + 1]);
        assertThatThrownBy(() -> DocumentFileParser.readResult(output)).isInstanceOf(IOException.class);

        Files.delete(output);
        Files.createDirectory(output);
        assertThatThrownBy(() -> DocumentFileParser.readResult(output)).isInstanceOf(IOException.class);
    }

    /** 이 테스트가 켠 추출 프로세스 하나. 옵션을 담은 파일(@.../document-extract-숫자/arguments)로 알아본다. */
    private static Optional<ProcessHandle> extractor() {
        return ProcessHandle.current()
                .children()
                .filter(child -> extractorFolder(child).isPresent())
                .findFirst();
    }

    private static Optional<Path> extractorFolder(ProcessHandle process) {
        return process.info().arguments().stream()
                .flatMap(Arrays::stream)
                .filter(argument -> argument.startsWith("@") && argument.contains("document-extract-"))
                .map(argument -> Path.of(argument.substring(1)).getParent())
                .findFirst();
    }

    private static void assertThreadsBecomeFree(DocumentFileParser parser) {
        ThreadPoolExecutor executor = (ThreadPoolExecutor) ReflectionTestUtils.getField(parser, "executor");
        await().atMost(Duration.ofSeconds(5))
                .untilAsserted(() -> assertThat(executor.getActiveCount()).isZero());
    }

    @Test
    @DisplayName("추출이 멈추지 않아도 스레드는 2개를 넘지 않고, 대기열에서 기다린 시간도 제한에 들어간다")
    void stuckExtraction() throws Exception {
        Duration timeout = Duration.ofMillis(500);
        DocumentFileParser shortParser = new DocumentFileParser(timeout);
        CountDownLatch release = new CountDownLatch(1);
        Set<Thread> workers = ConcurrentHashMap.newKeySet();
        MultipartFile stuck = new MockMultipartFile("file", new byte[] {1}) {
            @Override
            public InputStream getInputStream() throws IOException {
                workers.add(Thread.currentThread());
                awaitIgnoringInterrupt(release);
                return super.getInputStream();
            }
        };

        try (ExecutorService callers = Executors.newCachedThreadPool()) {
            try {
                // 스레드 2개를 모두 묶는다. 제한 시간이 지나 요청은 끝나도 추출은 계속 돈다.
                assertThat(callAll(callers, shortParser, stuck, DocumentFileParser.THREADS))
                        .allMatch(waited -> waited.compareTo(timeout) >= 0);

                // 대기열에서만 기다린 요청도 제한 시간에 끝난다. 자리를 비우므로 여러 번 해도 바로 거절되지 않는다.
                for (int i = 0; i < 2; i++) {
                    assertThat(callAll(callers, shortParser, stuck, DocumentFileParser.QUEUE_SIZE))
                            .allMatch(waited ->
                                    waited.compareTo(timeout) >= 0 && waited.compareTo(timeout.multipliedBy(5)) < 0);
                }

                // 대기열보다 많이 오면 넘친 만큼은 기다리지 않고 바로 포기한다
                assertThat(callAll(callers, shortParser, stuck, DocumentFileParser.QUEUE_SIZE + 3).stream()
                                .filter(waited -> waited.compareTo(timeout) < 0))
                        .hasSize(3);

                assertThat(workers).hasSize(DocumentFileParser.THREADS).allMatch(Thread::isDaemon);
            } finally {
                release.countDown();
            }
            // 묶였던 추출이 끝나면 스레드가 다시 빈다
            assertThreadsBecomeFree(shortParser);
        } finally {
            shortParser.close();
        }
    }

    /** 동시에 count 번 부르고, 모두 빈 값인지 확인한 뒤 각각 기다린 시간을 돌려준다. */
    private static List<Duration> callAll(
            ExecutorService callers, DocumentFileParser parser, MultipartFile file, int count) throws Exception {
        Callable<Duration> call = () -> {
            long start = System.nanoTime();
            assertThat(parser.extractText("application/pdf", file)).isEmpty();
            return Duration.ofNanos(System.nanoTime() - start);
        };
        List<Duration> waited = new ArrayList<>();
        for (Future<Duration> future : callers.invokeAll(Collections.nCopies(count, call))) {
            waited.add(future.get());
        }
        return waited;
    }

    private static void awaitIgnoringInterrupt(CountDownLatch latch) {
        while (true) {
            try {
                latch.await();
                return;
            } catch (InterruptedException e) {
                // 중단 신호를 무시하는 추출을 흉내 낸다
            }
        }
    }

    private String detect(String fileName, byte[] content) throws Exception {
        return parser.detectMimeType(fileName, new ByteArrayInputStream(content));
    }

    private Optional<String> extract(String mimeType, byte[] content) {
        return parser.extractText(mimeType, file(content));
    }

    private static MultipartFile file(byte[] content) {
        return new MockMultipartFile("file", content);
    }
}
