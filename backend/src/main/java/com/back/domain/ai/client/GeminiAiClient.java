package com.back.domain.ai.client;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpResponse.BodyHandlers;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;
import lombok.extern.slf4j.Slf4j;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Gemini 에 묻는 창구({@code generateContent}). Gemini 의 필드 이름과 오류 모양은 이 클래스 밖으로 내보내지 않는다.
 *
 * <p>보낸 글, 받은 글, 키는 로그와 예외에 남기지 않는다.
 */
@Slf4j
class GeminiAiClient implements AiClient {

    static final String BASE_URL = "https://generativelanguage.googleapis.com";

    // ai_call_logs.model 칸의 길이
    private static final int MODEL_LENGTH = 50;
    private static final Set<String> REFUSALS =
            Set.of("SAFETY", "RECITATION", "BLOCKLIST", "PROHIBITED_CONTENT", "SPII");
    // 잠시 뒤 다시 부르면 풀릴 수 있는 상태 번호. 429 는 한도라 다시 부르지 않는다.
    private static final Set<Integer> RETRIABLE = Set.of(500, 503);
    // 처음 부른 뒤 다시 부르기 전에 쉬는 시간. 개수가 다시 부르는 횟수다.
    private static final List<Duration> RETRY_WAITS = List.of(Duration.ofSeconds(2), Duration.ofSeconds(5));

    private final URI endpoint;
    private final GeminiProperties properties;
    private final Duration timeout;
    private final ObjectMapper objectMapper;
    private final HttpClient http;
    private final List<Duration> retryWaits;

    GeminiAiClient(String baseUrl, GeminiProperties properties, Duration timeout, ObjectMapper objectMapper) {
        this(baseUrl, properties, timeout, objectMapper, RETRY_WAITS);
    }

    GeminiAiClient(
            String baseUrl,
            GeminiProperties properties,
            Duration timeout,
            ObjectMapper objectMapper,
            List<Duration> retryWaits) {
        this.retryWaits = retryWaits;
        this.endpoint = URI.create(baseUrl + "/v1beta/models/" + properties.model() + ":generateContent");
        this.properties = properties;
        this.timeout = timeout;
        this.objectMapper = objectMapper;
        this.http = HttpClient.newBuilder().connectTimeout(timeout).build();
    }

    @Override
    public AiReply ask(AiPrompt prompt) {
        JsonNode root = send(prompt);
        JsonNode usage = root.path("usageMetadata");
        String model = root.path("modelVersion").asString(properties.model());
        model = model.substring(0, Math.min(model.length(), MODEL_LENGTH));
        Integer inputTokens = count(usage.path("promptTokenCount"));
        Integer outputTokens = count(usage.path("candidatesTokenCount"));
        Integer thoughtTokens = count(usage.path("thoughtsTokenCount"));
        if (outputTokens != null && thoughtTokens != null) {
            outputTokens += thoughtTokens;
        }

        JsonNode candidate = root.path("candidates").path(0);
        String finishReason = candidate.path("finishReason").asString("");
        AiFailure failure = null;
        if (root.path("promptFeedback").has("blockReason") || REFUSALS.contains(finishReason)) {
            failure = AiFailure.REFUSED;
        } else if (finishReason.equals("MAX_TOKENS")) {
            failure = AiFailure.TRUNCATED;
        } else if (!finishReason.equals("STOP")) {
            failure = AiFailure.PROVIDER_ERROR;
        }
        if (failure != null) {
            throw new AiCallException(failure, model, inputTokens, outputTokens);
        }

        StringBuilder text = new StringBuilder();
        for (JsonNode part : candidate.path("content").path("parts")) {
            if (!part.path("thought").asBoolean(false)) {
                text.append(part.path("text").asString(""));
            }
        }
        return new AiReply(unfence(text.toString()), model, inputTokens, outputTokens);
    }

    private JsonNode send(AiPrompt prompt) {
        Map<String, Object> body = Map.of(
                "systemInstruction", Map.of("parts", List.of(Map.of("text", prompt.instructions()))),
                "contents", List.of(Map.of("role", "user", "parts", List.of(Map.of("text", prompt.content())))),
                "generationConfig", Map.of("responseMimeType", "application/json"));
        try {
            HttpRequest request = HttpRequest.newBuilder(endpoint)
                    .timeout(timeout)
                    .header("Content-Type", "application/json")
                    .header("x-goog-api-key", properties.apiKey())
                    .POST(HttpRequest.BodyPublishers.ofByteArray(objectMapper.writeValueAsBytes(body)))
                    .build();
            HttpResponse<byte[]> response = sendOnce(request);
            // 다시 부르기와 쉬는 시간을 합친 상한은 AiCallService 가 지킨다. 넘으면 이 스레드를 멈춘다.
            for (Duration wait : retryWaits) {
                if (!RETRIABLE.contains(response.statusCode())) {
                    break;
                }
                Thread.sleep(wait);
                response = sendOnce(request);
            }
            if (response.statusCode() == 429) {
                throw new AiCallException(AiFailure.RATE_LIMITED);
            }
            if (response.statusCode() != 200) {
                throw new AiCallException(AiFailure.PROVIDER_ERROR);
            }
            return objectMapper.readTree(response.body());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AiCallException(AiFailure.INTERRUPTED);
        } catch (AiCallException e) {
            throw e;
        } catch (IOException | RuntimeException e) {
            // 원래 예외의 메시지에는 받은 글의 조각이나 키가 섞일 수 있어 잇지 않는다.
            throw new AiCallException(AiFailure.PROVIDER_ERROR);
        }
    }

    // 다시 부르다 멈춰도 까닭을 알 수 있게 답을 받을 때마다 남긴다. 받은 글은 남기지 않는다.
    private HttpResponse<byte[]> sendOnce(HttpRequest request) throws IOException, InterruptedException {
        HttpResponse<byte[]> response = http.send(request, BodyHandlers.ofByteArray());
        if (response.statusCode() != 200) {
            log.warn("Gemini 호출 실패: status={}", response.statusCode());
        }
        return response;
    }

    private static Integer count(JsonNode node) {
        return node.isNumber() ? node.asInt() : null;
    }

    // JSON 을 코드 블록 표시로 감싸 주는 경우가 있다.
    private static String unfence(String text) {
        String stripped = text.strip();
        if (!stripped.startsWith("```") || !stripped.endsWith("```") || stripped.indexOf('\n') < 0) {
            return stripped;
        }
        return stripped.substring(stripped.indexOf('\n') + 1, stripped.length() - 3)
                .strip();
    }
}
