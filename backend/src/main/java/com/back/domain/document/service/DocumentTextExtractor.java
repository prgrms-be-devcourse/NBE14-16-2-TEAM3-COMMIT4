package com.back.domain.document.service;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import org.apache.tika.exception.TikaException;
import org.apache.tika.extractor.EmbeddedDocumentExtractor;
import org.apache.tika.io.TikaInputStream;
import org.apache.tika.metadata.Metadata;
import org.apache.tika.metadata.TikaCoreProperties;
import org.apache.tika.parser.AutoDetectParser;
import org.apache.tika.parser.ParseContext;
import org.apache.tika.sax.BodyContentHandler;
import org.springframework.util.FileSystemUtils;
import org.xml.sax.ContentHandler;
import org.xml.sax.SAXException;

/**
 * 파일 하나에서 글자를 뽑고 끝나는 별도 프로세스 (Apache Tika). 서버가 아니라 {@link DocumentFileParser} 가 띄운다.
 *
 * <p>일부러 꼬아 만든 파일은 추출이 끝나지 않거나 메모리를 다 쓴다. 서버 안에서는 이런 추출을 확실히 멈출 방법이 없어서, 통째로 끝낼 수 있는
 * 프로세스에서 돌린다.
 */
final class DocumentTextExtractor {

    private DocumentTextExtractor() {}

    /**
     * args: mime type, 읽을 파일, 글자를 쓸 파일. 읽지 못하는 파일이면 2 로 끝난다. 1 은 자바가 이 클래스를 켜지 못했을 때도 나오는 번호라 쓰지 않는다.
     *
     * <p>글자를 다 쓴 뒤에도 스스로 끝나지 않는다. 서버가 결과를 읽고 임시 폴더를 지운 다음 이 프로세스를 끝낸다. 그 전에 서버가 죽으면 폴더를 지울
     * 쪽이 이 프로세스뿐이다.
     */
    public static void main(String[] args) {
        Path input = Path.of(args[1]);
        dieBeforeServer();
        Thread serverWatcher = exitWithServer(input.getParent());
        try {
            writeResult(Path.of(args[2]), extract(args[0], input).getBytes(StandardCharsets.UTF_8));
            serverWatcher.join();
        } catch (Exception | StackOverflowError e) {
            // 암호가 걸렸거나 깨진 파일이다. 메시지에 문서 내용이 섞일 수 있어 남기지 않는다.
        }
        cleanAndExit(input.getParent(), 2);
    }

    /** 서버는 output 이 보이면 다 쓴 것으로 안다. 그래서 다른 이름으로 다 쓴 뒤에 이름을 바꾼다. */
    private static synchronized void writeResult(Path output, byte[] text) throws IOException {
        Path writing = output.resolveSibling("output.writing");
        Files.write(writing, text);
        Files.move(writing, output, StandardCopyOption.ATOMIC_MOVE);
    }

    /** 임시 폴더를 지우고 끝난다. writeResult() 와 같은 잠금을 쥔 채 끝나므로, 지운 뒤에 결과가 다시 생기지 않는다. */
    private static synchronized void cleanAndExit(Path folder, int status) {
        try {
            // 추출이 아직 돌고 있으면 지우는 사이에 Tika 의 임시 파일이 생겨 실패할 수 있다. 폴더가 없어지면 더 생기지 않는다.
            for (int i = 0; i < 20; i++) {
                FileSystemUtils.deleteRecursively(folder.toFile());
                if (Files.notExists(folder)) {
                    break;
                }
                Thread.sleep(100);
            }
        } catch (InterruptedException e) {
            // 아래에서 바로 끝난다
        } finally {
            Runtime.getRuntime().halt(status);
        }
    }

    private static String extract(String mimeType, Path file) throws IOException, SAXException, TikaException {
        Metadata metadata = new Metadata();
        metadata.set(TikaCoreProperties.CONTENT_TYPE_USER_OVERRIDE, mimeType);
        ParseContext context = new ParseContext();
        context.set(EmbeddedDocumentExtractor.class, new SkipEmbedded());
        // 한도를 정하지 않으면 Tika 는 10만 자에서 멈춘다. 한도를 넘으면 예외가 나서 추출 실패가 된다.
        BodyContentHandler handler = new BodyContentHandler(DocumentFileParser.MAX_TEXT_LENGTH);
        try (TikaInputStream input = TikaInputStream.get(file)) {
            new AutoDetectParser().parse(input, handler, metadata, context);
        }
        return handler.toString().strip();
    }

    /** 메모리가 모자라면 리눅스 커널이 서버 대신 이 프로세스를 먼저 끝내게 한다. 리눅스가 아니면 파일이 없어서 그냥 넘어간다. */
    private static void dieBeforeServer() {
        try {
            Files.writeString(Path.of("/proc/self/oom_score_adj"), "1000");
        } catch (IOException e) {
            // 못 써도 추출은 할 수 있다
        }
    }

    /** 서버가 갑자기 죽으면 이어진 표준 입력이 끊긴다. 그때는 치워 줄 서버가 없으므로 임시 폴더를 직접 지우고 끝난다. */
    private static Thread exitWithServer(Path folder) {
        return Thread.ofPlatform().daemon().start(() -> {
            try {
                System.in.read();
            } catch (IOException e) {
                // 읽지 못하는 것도 끊긴 것이다
            }
            cleanAndExit(folder, 1);
        });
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
