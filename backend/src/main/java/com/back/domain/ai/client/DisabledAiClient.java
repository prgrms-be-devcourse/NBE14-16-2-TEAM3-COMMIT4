package com.back.domain.ai.client;

import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/** AI 서비스가 연결되기 전의 배포 환경용. 서버는 켜지고 AI 호출만 실패한다. 가짜 답이 사용자에게 나가지 않는다. */
@Profile("!local")
@Component
public class DisabledAiClient implements AiClient {

    @Override
    public AiReply ask(AiPrompt prompt) {
        throw new AiCallException(AiFailure.NOT_CONFIGURED);
    }
}
