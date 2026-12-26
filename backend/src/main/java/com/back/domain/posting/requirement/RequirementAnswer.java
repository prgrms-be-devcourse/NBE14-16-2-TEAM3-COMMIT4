package com.back.domain.posting.requirement;

import com.back.domain.posting.crawl.ContactRemover;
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
    // 조사, 연결 어미, 쉼표로 끝난 줄은 글머리표 없는 다음 줄과 한 문장이다. 낱말 끝 글자와 겹치는 가, 이, 서 따위는 보지 않고,
    // 과와 의는 학과, 협의 같은 낱말이면 뺀다. 그런 끝이 아닌 자리에서 끊긴 문장은 가려내지 못한다.
    private static final Pattern CONTINUED_LINE = Pattern.compile("(?<=(?:[을를은는와에로며,、]|에서|부터|까지|마다|및|하고|되고|이고|하여"
            + "|(?<![학결성효교통경])과|(?<![협회강합심논동주질건])의)[ \\t]{0,4})\\r?\\n"
            + "(?![ \\t]*(?:[-*·ㆍ•●▪■○◦※▶□◇▷☞①-⑳]|\\d{1,2}[.)]\\s|[가-하][.)]\\s))");
    private static final Pattern NUMBERING = Pattern.compile("^\\s*\\d{1,2}[.)]\\s+");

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
     *
     * @param everyLineListed 수집한 공고의 자격 글은 표시 없이 줄만 나눠 오기도 해, 한 문장이 이어지는 줄이 아니면 줄마다 나열한 항목으로 본다
     */
    boolean isRewrittenFrom(String source, boolean everyLineListed) {
        String compactSource = compact(source);
        boolean[] copied = new boolean[compactSource.length()];
        String lines = everyLineListed ? CONTINUED_LINE.matcher(source).replaceAll(" ") : source;
        Set<String> listed = lines.lines()
                .filter(line -> everyLineListed || LIST_LINE.matcher(line).find())
                .flatMap(SEGMENT::splitAsStream)
                .map(segment -> compact(NUMBERING.matcher(segment).replaceFirst("")))
                .filter(segment -> segment.length() <= MAX_LISTED)
                .collect(Collectors.toSet());
        for (Item item : requirements) {
            String content = item.content();
            if (content.length() > MAX_CONTENT || ContactRemover.containsContact(content)) {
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
