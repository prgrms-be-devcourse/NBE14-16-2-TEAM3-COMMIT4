package com.back.domain.posting.requirement;

import com.back.domain.posting.crawl.ContactRemover;
import com.back.domain.posting.entity.MatchMode;
import com.back.domain.posting.entity.RequirementKind;
import com.back.domain.reference.entity.Education;
import com.back.domain.reference.entity.JobCategory;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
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

    /** 버리는 까닭. 로그에 남기므로 글은 담지 않는다. 항목 번호는 0부터 세고, copied 는 원문과 겹친 글자 수다(겹침 검사가 아니면 null). */
    record Rejection(Check check, List<Integer> items, Integer copied) {}

    enum Check {
        TOO_LONG,
        CONTACT,
        COPIED,
        COPIED_TOGETHER
    }

    /**
     * 답의 문장을 남기면 안 되는 까닭. 비었으면 남겨도 된다. 요건은 다른 사람에게도 보일 수 있어, 문장이 길거나 원문을 그대로 옮겼거나 연락처가 들어 있으면 안
     * 된다. 여러 항목에 나눠 옮긴 것도 원문에서 이어지는 자리를 덮으면 옮긴 것으로 본다. 다만 원문에서 나열한 짧은 항목 하나와 똑같은 문장은 세지 않는다. 사람
     * 이름은 여기서 거르지 못한다.
     */
    List<Rejection> rejections(String source) {
        String compactSource = compact(source);
        // 항목마다 그 문장이 원문에서 덮는 자리
        Map<Integer, BitSet> covered = new LinkedHashMap<>();
        // 자격 글은 표시 없이 줄만 나눠 오기도 해, 한 문장이 이어지는 줄이 아니면 줄마다 나열한 항목으로 본다.
        Set<String> listed = CONTINUED_LINE
                .matcher(source)
                .replaceAll(" ")
                .lines()
                .flatMap(SEGMENT::splitAsStream)
                .map(segment -> compact(NUMBERING.matcher(segment).replaceFirst("")))
                .filter(segment -> segment.length() <= MAX_LISTED)
                .collect(Collectors.toSet());
        List<Rejection> rejections = new ArrayList<>();
        for (int index = 0; index < requirements.size(); index++) {
            String content = requirements.get(index).content();
            int found = rejections.size();
            if (content.length() > MAX_CONTENT) {
                rejections.add(new Rejection(Check.TOO_LONG, List.of(index), null));
            }
            if (ContactRemover.containsContact(content)) {
                rejections.add(new Rejection(Check.CONTACT, List.of(index), null));
            }
            String compact = compact(content);
            int longest = longestCopied(compact, compactSource);
            if (longest > MAX_COPIED) {
                rejections.add(new Rejection(Check.COPIED, List.of(index), longest));
            }
            // 이미 걸린 항목은 여러 항목이 이어지는지 볼 때 넣지 않는다.
            if (rejections.size() == found && !compact.isEmpty() && !listed.contains(compact)) {
                for (int at = compactSource.indexOf(compact); at >= 0; at = compactSource.indexOf(compact, at + 1)) {
                    covered.computeIfAbsent(index, key -> new BitSet()).set(at, at + compact.length());
                }
            }
        }
        BitSet copied = new BitSet();
        covered.values().forEach(copied::or);
        for (int start = copied.nextSetBit(0); start >= 0; start = copied.nextSetBit(copied.nextClearBit(start))) {
            int end = copied.nextClearBit(start);
            if (end - start > MAX_COPIED) {
                BitSet run = new BitSet();
                run.set(start, end);
                List<Integer> items = covered.entrySet().stream()
                        .filter(entry -> entry.getValue().intersects(run))
                        .map(Map.Entry::getKey)
                        .toList();
                rejections.add(new Rejection(Check.COPIED_TOGETHER, items, end - start));
            }
        }
        return rejections;
    }

    private static int longestCopied(String content, String source) {
        int longest = 0;
        for (int start = 0; start + longest < content.length(); start++) {
            while (start + longest < content.length()
                    && source.contains(content.substring(start, start + longest + 1))) {
                longest++;
            }
        }
        return longest;
    }

    private static String compact(String value) {
        return value.replaceAll("[^\\p{L}\\p{N}]+", "");
    }
}
