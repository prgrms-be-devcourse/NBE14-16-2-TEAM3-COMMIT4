package com.back.domain.posting.requirement;

import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * AI 에 보내기 전에 담당자 이름, 전화번호, 이메일을 지운다.
 *
 * <p>사람 이름은 글자만으로 알 수 없어 '담당자', '문의', '연락처' 뒤, '주무관' 앞, 연락처 바로 옆에 있는 것만 지운다. 그 밖의 곳에 적힌 이름(예: 혼자 적힌 '○○○ 팀장')은 남는다.
 */
final class ContactRemover {

    private static final String EMAIL = "[\\w.+-]+@[\\w-]+(?:\\.[\\w-]+)+";
    private static final String PHONE = "(?:\\+\\d[\\d\\-. ()]{7,}\\d" // 국제
            + "|(?<!\\d)\\(?0\\d{1,2}[-. )]{0,3}\\d{3,4}[-. ]{0,3}\\d{4}(?!\\d)" // 국내
            + "|(?<!\\d)1[568]\\d{2}[-. ]?\\d{4}(?!\\d))"; // 대표 번호
    private static final String TITLE = "(?:주무관|주임|대리|과장|차장|팀장|부장|계장|선생님|님)";
    private static final String NAME = "(?<![가-힣])[가-힣]{2,4}";

    // 순서대로 지운다. 이름은 연락처가 남아 있어야 자리를 알 수 있어 먼저 지운다.
    private static final List<Pattern> PATTERNS = Stream.of(
                    // "문의:" 뒤는 그 항목 끝까지
                    "(?:담당자|문의처|문의사항|문의|연락처)\\s*[:：][^\\n○●▪■•◦※]*",
                    "(?:담당자|문의처|연락처)[ \\t]+" + NAME + "\\s?" + TITLE,
                    // 직급이나 연락처 없이 이름만 적고 끝난 곳. 다른 낱말이 지워져도 이름이 나가는 것보다 낫다.
                    "(?m)(?<=(?:담당자|문의처|문의|연락처)[ \\t]{1,3})" + NAME + "(?=[ \\t]*(?:$|[,.)\\]/]))",
                    // 연락처 바로 앞의 말
                    NAME + "(?:\\s?" + TITLE + ")?\\s*[(\\[,:/]?\\s*☎?\\s*(?=" + PHONE + "|" + EMAIL + ")",
                    NAME + "\\s?주무관",
                    // 전화번호 바로 뒤 괄호 속 말
                    "(?<=\\d)\\s*\\(\\s*" + NAME + "(?:\\s?" + TITLE + ")?\\s*\\)",
                    EMAIL,
                    PHONE)
            .map(Pattern::compile)
            .toList();

    private ContactRemover() {}

    static String remove(String text) {
        String result = text;
        for (Pattern pattern : PATTERNS) {
            result = pattern.matcher(result).replaceAll("");
        }
        return result;
    }
}
