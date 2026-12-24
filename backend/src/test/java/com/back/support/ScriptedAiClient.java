package com.back.support;

import com.back.domain.ai.client.AiCallException;
import com.back.domain.ai.client.AiClient;
import com.back.domain.ai.client.AiFailure;
import com.back.domain.ai.client.AiPrompt;
import com.back.domain.ai.client.AiReply;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Queue;
import java.util.function.Function;

/** 테스트에서 쓰는 가짜 AI. 정해 둔 답과 실패를 차례로 준다. */
public class ScriptedAiClient implements AiClient {

    public static final String MODEL = "test-model";
    public static final int INPUT_TOKENS = 100;
    public static final int OUTPUT_TOKENS = 20;

    private final Queue<Function<AiPrompt, AiReply>> script = new ArrayDeque<>();
    private final List<AiPrompt> prompts = new ArrayList<>();

    public ScriptedAiClient reply(String json) {
        return then(prompt -> new AiReply(json, MODEL, INPUT_TOKENS, OUTPUT_TOKENS));
    }

    public ScriptedAiClient fail(AiFailure failure) {
        return then(prompt -> {
            throw new AiCallException(failure);
        });
    }

    public synchronized ScriptedAiClient then(Function<AiPrompt, AiReply> next) {
        script.add(next);
        return this;
    }

    /** 지금까지 받은 요청. */
    public synchronized List<AiPrompt> prompts() {
        return List.copyOf(prompts);
    }

    @Override
    public AiReply ask(AiPrompt prompt) {
        Function<AiPrompt, AiReply> next;
        synchronized (this) {
            prompts.add(prompt);
            next = script.remove();
        }
        return next.apply(prompt);
    }
}
