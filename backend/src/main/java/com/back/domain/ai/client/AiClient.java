package com.back.domain.ai.client;

/**
 * AI 서비스에 묻는 창구. AI 서비스를 바꾸면 이 구현만 바꾼다.
 *
 * <p>기능 코드는 이것을 직접 쓰지 않고 {@link com.back.domain.ai.service.AiCallService}를 쓴다. 그래야 횟수를 확인하고 기록이 남는다.
 */
public interface AiClient {

    /**
     * 한 번 묻고 답을 받는다. 서비스가 잠깐 붐벼 실패하면 구현이 안에서 다시 부를 수 있다. 호출 기록과 횟수는 이 메서드를 부른 것 한 번을 한 번으로 센다.
     *
     * @throws AiCallException 답을 받지 못했거나, AI 가 거절했거나, 답이 잘렸을 때
     */
    AiReply ask(AiPrompt prompt);

    /** 물어볼 AI 서비스가 있는지. 없으면 뒤에서 도는 작업은 부르지 않는다. */
    default boolean isConnected() {
        return true;
    }
}
