package com.back.domain.ai.client;

import org.springframework.stereotype.Component;

/** AI 서비스가 연결되기 전까지 쓴다. 서버는 켜지고 AI 호출만 실패한다. 가짜 답이 사용자에게 나가지 않는다. */
@Component
public class DisabledAiClient implements AiClient {

    @Override
    public AiReply ask(AiPrompt prompt) {
        throw new AiCallException(AiFailure.NOT_CONFIGURED);
    }

    @Override
    public boolean isConnected() {
        return false;
    }
}
