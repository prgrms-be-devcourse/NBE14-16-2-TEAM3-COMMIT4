package com.back.domain.ai.config;

import com.back.domain.ai.client.AiFailure;
import com.back.domain.ai.entity.AiCallType;
import io.micrometer.core.instrument.Meter;
import io.micrometer.core.instrument.Tag;
import io.micrometer.core.instrument.Tags;
import io.micrometer.core.instrument.binder.MeterBinder;
import io.micrometer.core.instrument.config.MeterFilter;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** AI 호출 숫자({@code ai.call.*})의 모델 이름표를 정리하고, 켜자마자 0 으로 만들어 둔다. */
@Configuration
public class AiMeterConfig {

    private static final String MODEL = "model";
    private static final String NONE = "none";
    private static final String OTHER = "other";
    // 설정한 모델 이름. AI 서비스를 바꾸면 여기도 바꾼다.
    private static final String CONFIGURED_MODEL = "${app.ai.gemini.model:}";

    @Bean
    static MeterFilter aiModelTagFilter(@Value(CONFIGURED_MODEL) String configuredModel) {
        return modelTagFilter(configuredModel);
    }

    @Bean
    static MeterBinder aiZeroMeters(@Value(CONFIGURED_MODEL) String configuredModel) {
        return zeroMeters(configuredModel);
    }

    /** 응답에 온 모델 이름은 값의 범위가 정해지지 않아, 설정한 이름과 none 이 아니면 other 로 묶는다. */
    static MeterFilter modelTagFilter(String configuredModel) {
        return new MeterFilter() {
            @Override
            public Meter.Id map(Meter.Id id) {
                String model = id.getTag(MODEL);
                if (!id.getName().startsWith("ai.call.")
                        || model == null
                        || model.equals(NONE)
                        || (!configuredModel.isBlank() && model.equals(configuredModel))) {
                    return id;
                }
                return id.withTag(Tag.of(MODEL, OTHER));
            }
        };
    }

    /** 첫 호출 때 숫자가 생기면 Grafana 의 "늘어난 수"에서 그 첫 건이 빠진다. */
    static MeterBinder zeroMeters(String configuredModel) {
        Set<String> models = new LinkedHashSet<>(List.of(OTHER, NONE));
        if (!configuredModel.isBlank()) {
            models.add(configuredModel);
        }
        return registry -> {
            for (AiCallType type : AiCallType.values()) {
                for (Tags outcome : outcomes()) {
                    for (String model : models) {
                        Tags tags = outcome.and("type", type.name(), MODEL, model);
                        registry.timer("ai.call.duration", tags);
                        registry.counter("ai.call.tokens.input", tags);
                        registry.counter("ai.call.tokens.output", tags);
                    }
                }
            }
        };
    }

    private static List<Tags> outcomes() {
        List<Tags> outcomes = new ArrayList<>();
        outcomes.add(Tags.of("result", "success", "reason", NONE));
        for (AiFailure failure : AiFailure.values()) {
            outcomes.add(Tags.of("result", "failure", "reason", failure.name()));
        }
        return outcomes;
    }
}
