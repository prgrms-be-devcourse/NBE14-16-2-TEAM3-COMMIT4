package com.back.domain.posting.requirement;

import com.back.domain.posting.entity.MatchMode;
import com.back.domain.posting.entity.RequirementKind;
import com.back.domain.reference.entity.Education;
import com.back.domain.reference.entity.JobCategory;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.util.Arrays;
import java.util.List;
import java.util.regex.Pattern;

/** AI 가 공고에서 뽑은 답. */
record RequirementAnswer(
        Integer minCareerYears,
        Integer maxCareerYears,
        String jobCategory,
        @NotNull List<@NotNull @Valid Item> requirements) {

    record Item(
            @NotNull RequirementKind kind,
            @NotBlank String content,
            List<SkillRef> skills,
            MatchMode matchMode,
            Integer minCareerYears,
            Education minEducation,
            String talentTag) {}

    record SkillRef(String name, Integer minScore) {}

    private static final int MAX_CONTENT = 80;
    // 띄어쓰기를 뺀 글자가 이보다 길게 원문과 그대로 겹치면 옮겨 적은 것으로 본다.
    private static final int MAX_COPIED = 30;
    private static final Pattern CONTACT =
            Pattern.compile("[\\w.+-]+@[\\w-]+\\.\\w+|0\\d{1,2}[-. )]?\\d{3,4}[-. ]?\\d{4}");

    /** 목록에 없는 값이면 null. 잘못 적은 직무 하나 때문에 요건까지 버리지 않도록 글자로 받는다. */
    JobCategory category() {
        return Arrays.stream(JobCategory.values())
                .filter(value -> value.name().equals(jobCategory))
                .findFirst()
                .orElse(null);
    }

    /**
     * 원문을 저장하지 않는 공고의 답으로 남겨도 되는지. 요건 문장이 길거나, 원문을 그대로 옮겼거나, 연락처가 들어 있으면 안 된다.
     */
    boolean isRewrittenFrom(String source) {
        String compactSource = compact(source);
        return requirements.stream().allMatch(item -> {
            String content = item.content();
            if (content.length() > MAX_CONTENT || CONTACT.matcher(content).find()) {
                return false;
            }
            String compact = compact(content);
            for (int start = 0; start + MAX_COPIED < compact.length(); start++) {
                if (compactSource.contains(compact.substring(start, start + MAX_COPIED + 1))) {
                    return false;
                }
            }
            return true;
        });
    }

    private static String compact(String value) {
        return value.replaceAll("\\s+", "");
    }
}
