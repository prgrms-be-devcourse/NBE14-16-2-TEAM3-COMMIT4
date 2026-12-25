package com.back.domain.document.service;

import jakarta.validation.constraints.NotNull;
import java.util.List;
import tools.jackson.databind.JsonNode;

/**
 * AI 가 문서에서 읽은 답. 읽은 것이 없으면 빈 목록이고, 목록이 아예 없으면 틀린 답이다.
 *
 * <p>목록에 없는 이름이나 이상한 숫자 하나 때문에 검토 전체가 실패하지 않도록 이름은 글자로, 숫자는 JSON 그대로 받아 저장할 때 거른다.
 */
record DocumentReviewAnswer(
        @NotNull List<String> jobCategories,
        JsonNode careerYears,
        String education,
        @NotNull List<SkillItem> skills,
        @NotNull List<String> regions,
        @NotNull List<String> experiences,
        @NotNull List<String> talentTags) {

    record SkillItem(String name, JsonNode score) {}
}
