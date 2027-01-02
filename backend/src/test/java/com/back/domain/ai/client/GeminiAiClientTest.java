package com.back.domain.ai.client;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

import com.back.domain.ai.entity.AiCallType;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** 내 컴퓨터의 가짜 서버에만 요청한다. 실제 Gemini 는 부르지 않는다. */
@ExtendWith(OutputCaptureExtension.class)
class GeminiAiClientTest {

    private static final String KEY = "test-only-key";
    private static final String SECRET = "보낸글표식";

    private final ObjectMapper objectMapper = new ObjectMapper();
    private final AiPrompt prompt = new AiPrompt(AiCallType.REQUIREMENT, "지시문", SECRET);

    private HttpServer server;
    private int status = 200;
    // 먼저 쓸 상태 번호. 비면 status 를 쓴다.
    private final Queue<Integer> statuses = new ConcurrentLinkedQueue<>();
    private final AtomicInteger requests = new AtomicInteger();
    private String response;
    private String requestPath;
    private String requestKey;
    private JsonNode requestBody;

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getByAddress(new byte[] {127, 0, 0, 1}), 0), 0);
        server.createContext("/", exchange -> {
            requestPath = exchange.getRequestURI().toString();
            requestKey = exchange.getRequestHeaders().getFirst("x-goog-api-key");
            requestBody = objectMapper.readTree(exchange.getRequestBody().readAllBytes());
            byte[] body = response.getBytes(StandardCharsets.UTF_8);
            requests.incrementAndGet();
            Integer next = statuses.poll();
            exchange.sendResponseHeaders(next == null ? status : next, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    private GeminiAiClient client() {
        return client(Duration.ofSeconds(5), Duration.ofMillis(1));
    }

    private GeminiAiClient client(Duration timeout, Duration wait) {
        return new GeminiAiClient(
                "http://127.0.0.1:" + server.getAddress().getPort(),
                new GeminiProperties(KEY, "gemini-test"),
                timeout,
                objectMapper,
                List.of(wait, wait));
    }

    private static String reply(String finishReason, String text) {
        return """
                {"candidates": [{"finishReason": "%s", "content": {"parts": [
                    {"thought": true, "text": "생각"}, {"text": "%s"}]}}],
                 "usageMetadata": {"promptTokenCount": 11, "candidatesTokenCount": 7, "thoughtsTokenCount": 2},
                 "modelVersion": "gemini-test-001"}
                """.formatted(finishReason, text);
    }

    @Test
    @DisplayName("지시문과 글을 보내고 답과 토큰 수를 받는다. 키는 머리글에만 있다")
    void asks() {
        response = reply("STOP", "```json\\n{\\\"a\\\": 1}\\n```");

        AiReply reply = client().ask(prompt);

        assertThat(reply.json()).isEqualTo("{\"a\": 1}");
        assertThat(reply.model()).isEqualTo("gemini-test-001");
        assertThat(reply.inputTokens()).isEqualTo(11);
        assertThat(reply.outputTokens()).isEqualTo(9);
        assertThat(requestPath).isEqualTo("/v1beta/models/gemini-test:generateContent");
        assertThat(requestKey).isEqualTo(KEY);
        assertThat(requestBody.at("/systemInstruction/parts/0/text").asString()).isEqualTo("지시문");
        assertThat(requestBody.at("/contents/0/parts/0/text").asString()).isEqualTo(SECRET);
        assertThat(requestBody.at("/generationConfig/responseMimeType").asString())
                .isEqualTo("application/json");
    }

    @ParameterizedTest
    @CsvSource({
        "MAX_TOKENS, TRUNCATED",
        "SAFETY, REFUSED",
        "PROHIBITED_CONTENT, REFUSED",
        "SPII, REFUSED",
        "OTHER, PROVIDER_ERROR"
    })
    @DisplayName("답이 끝까지 오지 않으면 까닭을 바꿔 알리고 쓴 토큰 수를 남긴다")
    void unfinished(String finishReason, AiFailure expected) {
        response = reply(finishReason, "일부");

        AiCallException e = catchThrowableOfType(AiCallException.class, () -> client().ask(prompt));

        assertThat(e.getFailure()).isEqualTo(expected);
        assertThat(e.getInputTokens()).isEqualTo(11);
    }

    @ParameterizedTest
    @CsvSource(
            delimiter = ';',
            value = {
                "429; {\"error\": \"보낸글표식\"}; RATE_LIMITED",
                "500; {\"error\": \"보낸글표식\"}; PROVIDER_ERROR",
                "200; {\"promptFeedback\": {\"blockReason\": \"SAFETY\"}}; REFUSED",
                "200; 보낸글표식 JSON 아님; PROVIDER_ERROR",
                "200; {}; PROVIDER_ERROR"
            })
    @DisplayName("오류는 까닭만 남기고 받은 글과 키는 예외와 로그에 남기지 않는다")
    void errors(int code, String body, AiFailure expected, CapturedOutput output) {
        status = code;
        response = body;

        AiCallException e = catchThrowableOfType(AiCallException.class, () -> client().ask(prompt));

        assertThat(e.getFailure()).isEqualTo(expected);
        assertThat(e).hasNoCause();
        assertThat(e.getMessage()).doesNotContain(SECRET, KEY);
        assertThat(output.getAll()).doesNotContain(SECRET, KEY);
    }

    @ParameterizedTest
    @ValueSource(ints = {500, 503})
    @DisplayName("잠시 붐비거나 서버 쪽에서 실패하면 다시 불러 답을 받는다")
    void retries(int code) {
        statuses.add(code);
        response = reply("STOP", "답");

        assertThat(client().ask(prompt).json()).isEqualTo("답");
        assertThat(requests).hasValue(2);
    }

    @Test
    @DisplayName("계속 붐비면 세 번까지만 부르고 서비스 오류다")
    void givesUp() {
        status = 503;
        response = "{}";

        AiCallException e = catchThrowableOfType(AiCallException.class, () -> client().ask(prompt));

        assertThat(e.getFailure()).isEqualTo(AiFailure.PROVIDER_ERROR);
        assertThat(requests).hasValue(3);
    }

    @ParameterizedTest
    @ValueSource(ints = {400, 401, 403, 429, 504})
    @DisplayName("다시 불러도 나아지지 않는 오류는 한 번만 부른다")
    void doesNotRetry(int code) {
        status = code;
        response = "{}";

        AiCallException e = catchThrowableOfType(AiCallException.class, () -> client().ask(prompt));

        assertThat(e).isNotNull();
        assertThat(requests).hasValue(1);
    }

    @Test
    @DisplayName("다시 부르려고 쉬는 동안 멈추라고 하면 더 부르지 않는다. 전체 제한 시간은 이렇게 지킨다")
    void stopsWhileWaiting(CapturedOutput output) throws Exception {
        status = 503;
        response = "{}";
        GeminiAiClient client = client(Duration.ofSeconds(5), Duration.ofSeconds(30));
        FutureTask<AiReply> task = new FutureTask<>(() -> client.ask(prompt));
        Thread thread = Thread.ofVirtual().start(task);
        // 상태 번호 로그는 답을 받은 뒤에 남는다. 그 뒤 시간을 정해 멈춰 있으면 쉬는 중이다.
        long deadline = System.nanoTime() + Duration.ofSeconds(5).toNanos();
        while (!(output.getAll().contains("status=503") && thread.getState() == Thread.State.TIMED_WAITING)) {
            assertThat(task.isDone()).as("쉬기 전에 끝남").isFalse();
            assertThat(System.nanoTime()).as("5초 안에 쉬지 않음").isLessThan(deadline);
            Thread.sleep(5);
        }

        // AiCallService 가 app.ai.timeout 을 넘기면 하는 일이다.
        thread.interrupt();

        assertThat(thread.join(Duration.ofSeconds(5))).isTrue();
        assertThat(catchThrowableOfType(ExecutionException.class, task::get).getCause())
                .isInstanceOfSatisfying(
                        AiCallException.class, e -> assertThat(e.getFailure()).isEqualTo(AiFailure.INTERRUPTED));
        assertThat(requests).hasValue(1);
    }

    @ParameterizedTest
    @ValueSource(ints = {400, 429, 503})
    @DisplayName("실패하면 상태 번호를 로그에 남기고 받은 글과 키는 남기지 않는다")
    void logsStatus(int code, CapturedOutput output) {
        status = code;
        response = "{\"error\": \"" + SECRET + "\"}";

        catchThrowableOfType(AiCallException.class, () -> client().ask(prompt)).getFailure();

        assertThat(output.getAll()).contains("status=" + code).doesNotContain(SECRET, KEY);
    }

    @Test
    @DisplayName("연결할 수 없으면 서비스 오류다")
    void unreachable() {
        GeminiAiClient client = client();
        server.stop(0);

        AiCallException e = catchThrowableOfType(AiCallException.class, () -> client.ask(prompt));

        assertThat(e.getFailure()).isEqualTo(AiFailure.PROVIDER_ERROR);
    }

    @Test
    @DisplayName("키가 있을 때만 Gemini 를 쓰고, 없으면 부르지 않는 창구를 쓴다")
    void chosenByKey() {
        ApplicationContextRunner runner = new ApplicationContextRunner()
                .withUserConfiguration(AiClientConfig.class)
                .withBean(ObjectMapper.class, () -> objectMapper)
                .withBean(
                        com.back.domain.ai.config.AiProperties.class,
                        () -> new com.back.domain.ai.config.AiProperties(
                                java.util.Map.of(AiCallType.BASE_REVIEW, 1, AiCallType.ANALYSIS, 1),
                                null,
                                Duration.ofSeconds(1),
                                true));

        runner.run(context -> assertThat(context.getBean(AiClient.class))
                .isInstanceOf(DisabledAiClient.class)
                .satisfies(client -> assertThat(client.isConnected()).isFalse()));
        runner.withPropertyValues("app.ai.gemini.api-key=" + KEY)
                .run(context -> assertThat(context.getBean(AiClient.class)).isInstanceOf(GeminiAiClient.class));
    }
}
