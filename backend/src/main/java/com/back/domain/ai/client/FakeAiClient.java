package com.back.domain.ai.client;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import org.springframework.context.annotation.Profile;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

/**
 * 내 컴퓨터(local 프로필)에서 쓰는 가짜 AI. 키 없이 화면과 흐름을 볼 수 있다.
 *
 * <p>종류마다 {@code resources/ai/fake/{종류}.json}에 적어 둔 답을 준다. 답의 모양은 기능마다 달라서 파일은 그 기능을 만들 때 더한다.
 * 파일이 없으면 NOT_CONFIGURED 로 실패한다.
 */
@Profile("local")
@Component
public class FakeAiClient implements AiClient {

    static final String MODEL = "fake";

    @Override
    public AiReply ask(AiPrompt prompt) {
        ClassPathResource example = new ClassPathResource("ai/fake/" + prompt.callType() + ".json");
        if (!example.exists()) {
            throw new AiCallException(AiFailure.NOT_CONFIGURED, MODEL, null, null);
        }
        try {
            return new AiReply(example.getContentAsString(StandardCharsets.UTF_8), MODEL, 0, 0);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
