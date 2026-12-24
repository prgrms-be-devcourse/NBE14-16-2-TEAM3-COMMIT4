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
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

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
    // 띄어쓰기와 문장 부호를 뺀 글자가 이보다 길게 원문과 그대로 겹치면 옮겨 적은 것으로 본다.
    private static final int MAX_COPIED = 30;
    // "경력 3년 이상"처럼 원문에 따로 적힌 항목은 더 줄여 쓸 수 없다. 이 길이까지는 통째로 옮겨도 된다.
    private static final int MAX_LISTED = 20;
    private static final Pattern SEGMENT = Pattern.compile("[\\n\\r/|•●▪■○◦※]+");
    // 글머리표나 번호로 시작하거나 구분 기호로 나눈 줄만 나열한 항목으로 본다. 그런 표시가 없는 짧은 줄은 긴 문장이 끊긴 것일 수 있다.
    private static final Pattern LIST_LINE =
            Pattern.compile("^\\s*(?:[-*·ㆍ▶□◇▷☞①-⑳]|\\d{1,2}[.)]\\s|[가-하][.)]\\s)|[/|•●▪■○◦※]");
    private static final Pattern NUMBERING = Pattern.compile("^\\s*\\d{1,2}[.)]\\s+");
    private static final Pattern CONTACT = Pattern.compile(
            "[\\w.+-]+@[\\w-]+\\.\\w+" // 이메일
                    + "|\\+\\d[\\d\\-. ()]{7,}\\d" // 국제 전화번호
                    + "|0\\d{1,2}[-. )]{0,3}\\d{3,4}[-. ]{0,3}\\d{4}"); // 국내 전화번호

    /** 목록에 없는 값이면 null. 잘못 적은 직무 하나 때문에 요건까지 버리지 않도록 글자로 받는다. */
    JobCategory category() {
        return Arrays.stream(JobCategory.values())
                .filter(value -> value.name().equals(jobCategory))
                .findFirst()
                .orElse(null);
    }

    /**
     * 답의 문장을 남겨도 되는지. 요건은 다른 사람에게도 보일 수 있어, 문장이 길거나 원문을 그대로 옮겼거나 연락처가 들어 있으면 안 된다.
     * 여러 항목에 나눠 옮긴 것도 원문에서 이어지는 자리를 덮으면 옮긴 것으로 본다. 다만 원문에서 나열한 짧은 항목 하나와 똑같은 문장은 세지 않는다. 사람 이름은
     * 여기서 거르지 못한다.
     */
    boolean isRewrittenFrom(String source) {
        String compactSource = compact(source);
        boolean[] copied = new boolean[compactSource.length()];
        Set<String> listed = source.lines()
                .filter(line -> LIST_LINE.matcher(line).find())
                .flatMap(SEGMENT::splitAsStream)
                .map(segment -> compact(NUMBERING.matcher(segment).replaceFirst("")))
                .filter(segment -> segment.length() <= MAX_LISTED)
                .collect(Collectors.toSet());
        for (Item item : requirements) {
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
            if (!compact.isEmpty() && !listed.contains(compact)) {
                for (int at = compactSource.indexOf(compact); at >= 0; at = compactSource.indexOf(compact, at + 1)) {
                    Arrays.fill(copied, at, at + compact.length(), true);
                }
            }
        }
        int run = 0;
        for (boolean each : copied) {
            run = each ? run + 1 : 0;
            if (run > MAX_COPIED) {
                return false;
            }
        }
        return true;
    }

    private static String compact(String value) {
        return value.replaceAll("[^\\p{L}\\p{N}]+", "");
    }
}
