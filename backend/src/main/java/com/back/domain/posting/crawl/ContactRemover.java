package com.back.domain.posting.crawl;

import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 담당자 이름, 전화번호, 이메일을 지운다. AI 에 보내는 글과 AI 가 낸 답에 같이 쓴다.
 *
 * <p>사람 이름은 글자만으로 알 수 없어 '담당자', '채용담당', '성명', '문의', '연락처' 뒤, '담당:' 뒤의 세 글자 이름, 줄 처음의 직급 앞, '주무관' 앞, 연락처 바로 옆에 있는 것만 지운다. 영어 이름은 'Recruiter:', 'Hiring Manager:', 'Contact:' 뒤에 있는 것만 지운다. 그 밖의
 * 곳에 적힌 이름은 남는다.
 */
public final class ContactRemover {

    // 여러 가지 붙임표와 빼기표
    private static final Pattern DASHES = Pattern.compile("[\\u2010-\\u2015\\u2212\\uFE63\\uFF0D]");

    // 지우기 전에 이어진 공백과 빈 줄을 하나로 줄인다. 그대로 두면 길이의 제곱, 세제곱으로 느려지는 패턴이 있다.
    // 전각 ASCII. NFKC 는 10² 를 102 로 바꾸는 것처럼 요건의 뜻을 바꿔 쓰지 않는다.
    private static final Pattern FULL_WIDTH = Pattern.compile("[\\uFF01-\\uFF5E]");
    private static final Pattern SPACES = Pattern.compile("[\\s\\u00a0\\u3000&&[^\\n]]+");
    private static final Pattern LINE_BREAKS = Pattern.compile(" ?\\n[ \\n]*");

    // 긴 글에서 느려지지 않게 길이를 묶는다. "(at)", "[at]" 로 적은 것과 앞뒤를 띄어 적은 것도 본다. 이어진 공백은 먼저 하나로 줄인다.
    // "@" 는 앞뒤에 줄바꿈이 하나 낀 것도 본다. "Python @ 3.11" 같은 버전을 남기려고 마지막 점 뒤가 영문 두 글자로 시작해야 메일이다.
    private static final String EMAIL = "[\\w.+-]{1,64}(?:[ \\n]?@[ \\n]?| ?[(\\[] ?(?i:at) ?[)\\]] ?)"
            + "(?:[\\w-]{1,63}\\.){1,10}[A-Za-z]{2}[\\w-]*";
    private static final String PHONE = "(?:\\+\\d[\\d\\-. ()]{7,}\\d" // 국제
            + "|(?<!\\d)\\(?(?:050\\d|0\\d{1,2})[-. )]{0,3}\\d{3,4}[-. ]{0,3}\\d{4}(?!\\d)" // 국내
            + "|(?<!\\d)1[568]\\d{2}[-. ]?\\d{4}(?!\\d))"; // 대표 번호
    private static final String TITLE = "(?:주무관|주임|대리|과장|차장|팀장|부장|계장|선생님|님)";
    private static final String NAME = "(?<![가-힣])[가-힣]{2,4}";
    private static final String SURNAME =
            "(?:남궁|선우|황보|제갈|[김이박최정강조윤장임한오서신권황안송전류유홍고문양손배백허남심노하곽성차주우구민나진지엄채원천방공현함변염여추도소석선설마길연위왕금옥육맹모탁국은편])";
    // 요건에 흔한 '개발 팀장', '응대' 같은 말을 지우지 않게, 직급이나 연락처가 따르지 않을 수 있는 자리에서는 성으로 시작하는 것만 본다.
    private static final String PERSON = "(?<![가-힣])(?!(?:우대|이상|채용|모집|지원|안내|전화)(?![가-힣]))" + SURNAME + "[가-힣]{1,3}";
    // 표지가 약하거나 없는 자리에서는 성 뒤에 두 글자인 것만 본다. '홍보', '회계' 같은 업무 이름을 남기려는 것이다.
    private static final String FULL_NAME = "(?<![가-힣])"
            + "(?!(?:전공자|우수자|우대자|경력자|지원자|이상자|선임자|임용자|장애인|유자격|조리사|전문가|전산직|정규직)(?![가-힣]))" + SURNAME
            + "[가-힣]{2}(?=(?:에게|께|" + TITLE + ")?(?![가-힣]))";
    private static final String CONTACT_WORD = "(?:담당자명?|(?<![가-힣])성명" + "|(?<!전)문의처|(?<!전)문의사항|(?<!전)문의|연락처)";
    // 이름 모양일 때만 지우는 자리의 표지. '채용담당:' 뒤에는 업무 요건이 오기도 해 줄 끝까지 지우지 않는다.
    private static final String NAME_LABEL = "(?:(?<![가-힣])채용 ?담당(?:자명?)?|" + CONTACT_WORD + ")";
    private static final String BULLETS = "○●▪■•◦※";
    // "지원자격:" 처럼 다음 요건이 시작되는 자리
    private static final String NEXT_REQUIREMENT =
            "(?:지원\\s?자격|응시\\s?자격|자격\\s?요건|자격|우대\\s?사항|우대\\s?내용|우대\\s?조건|우대|필수|학력|경력)[ \\t]*[:：]";

    private static final String LINE_MARK = "[ \\t\\-*·" + BULLETS + "]*";
    // 묶음을 되풀이하는 곳은 "++", "*+" 로 쓴다. 되돌아갈 자리를 쌓으면 같은 모양이 수천 번 이어지는 본문에서 스택이 넘친다.
    // 영어 표지로 줄이 끝나거나 그 줄에 표지만 있으면 글이 있는 다음 한 줄을 모양과 상관없이 지운다. 이름 모양은 맞힐 수 없다.
    // 'Contact:' 바로 뒤가 요건 한 줄이면 함께 지워지지만, 개인 정보를 지키는 것이 먼저라 받아들인다.
    private static final Pattern LINE_AFTER_ENGLISH_LABEL =
            Pattern.compile("(?im)(?:(?:(?<![a-z])(?:recruiter|hiring manager|contact person|contact)[ \\t]*[:：]"
                    + "|^" + LINE_MARK + "(?:recruiter|hiring manager|contact person|contact))"
                    + "[ \\t]*(?:\\r?\\n" + LINE_MARK + ")++)++[^\\r\\n]*");
    // 대문자로 시작하는 영어 낱말 2~3개(쉼표로 나눈 성, 이름 포함) 뒤에 메일이나 전화만 있는 줄. 'Microsoft Excel' 같은 요건도 이 모양이면
    // 지워지지만 받아들인다.
    private static final String ENGLISH_WORD = "[\\p{Lu}&&\\p{IsLatin}][\\p{IsLatin}'’\\-]*\\.?";
    private static final String ENGLISH_NAME_LINE = ENGLISH_WORD + "(?:(?:[ \\t]*,[ \\t]*|[ \\t]+)" + ENGLISH_WORD
            + "){1,2}(?=(?:[ \\t,:\\-<(\\[☎]*(?:" + EMAIL + "|" + PHONE + ")[ \\t>)\\]]*)*+[ \\t]*$)";
    // "담당자" 뒤는 요건이 오는 일이 있어, 다음 줄이 한글 이름이나 영어 이름 줄 모양일 때만 지운다. 콜론이 없으면 '회계 담당자' 같은 직무 제목과
    // 가리려고 그 줄에 표지만 있을 때만 본다.
    private static final Pattern NAME_AFTER_LABEL_LINE = Pattern.compile("(?m)(?:" + NAME_LABEL + "[ \\t]*[:：]"
            + "|^" + LINE_MARK + "(?:(?:채용|인사)[ \\t]*){0,2}" + NAME_LABEL + ")"
            + "[ \\t]*(?:\\r?\\n[ \\t]*)++" + LINE_MARK
            + "(?:(?:[가-힣A-Za-z]{1,10}(?:팀|부|과|실|센터)[ \\t]+)?"
            + "(?!(?:신입|전공|성별|연령|서류|마감)(?![가-힣]))" + PERSON + "(?:[ \\t]?" + TITLE + ")?"
            + "(?=[ \\t]*(?:$|[,(/|\\[☎]|" + PHONE + "|" + EMAIL + "))"
            + "|" + ENGLISH_NAME_LINE + ")");

    // "담당: 홍길동", "담당자(홍길동)". '담당'만 있는 표지는 '담당 업무'가 흔해 콜론이나 괄호가 있고 이름 모양일 때만 지운다.
    private static final Pattern NAME_AFTER_WEAK_LABEL =
            Pattern.compile("(?:(?<![가-힣])(?:(?:채용|인사) ?)?담당|" + NAME_LABEL + ") ?[:(\\[] ?\\n?" + FULL_NAME + "(?: ?"
                    + TITLE + ")?(?: ?(?:[,·/]|및|와|과) ?" + FULL_NAME + "(?: ?" + TITLE + ")?)*+[)\\]]?");
    // 전화번호나 메일 바로 뒤의 이름. 연락처는 남겨 두고(1번 묶음) 이름만 지운다.
    private static final Pattern NAME_AFTER_CONTACT = Pattern.compile(
            "((?:" + PHONE + "|" + EMAIL
                    + ")[ )\\]]{0,2}[,/(\\[\\-:|]? ?\\n?)(?:담당자? ?)?" + FULL_NAME + "(?: ?(?:" + TITLE
                    + "|연구원|책임|선임|교수|사원|실장|담당자?))?"
                    + "(?= ?(?:$|[,.)\\]/|(]))",
            Pattern.MULTILINE);

    // 표지 뒤를 줄 끝까지 지우는 규칙. 이름 모양 규칙보다 먼저 쓴다. 이름만 먼저 지우면 표지가 사라져 뒤의 이름이 남는다.
    private static final List<Pattern> REST_OF_LINE = List.of(
            // 영어 공고의 "Recruiter:" 뒤는 그 줄 끝까지
            Pattern.compile("(?i)(?<![a-z])(?:recruiter|hiring manager|contact person|contact)[ \\t]*[:：][^\\n]*"),
            // "문의:" 뒤는 그 줄이나 항목 끝, 또는 다음 요건 앞까지
            Pattern.compile(CONTACT_WORD + "[ \\t]*[:：](?:(?!" + NEXT_REQUIREMENT + ")[^\\n" + BULLETS + "])*+"));

    // 순서대로 지운다. 이름은 연락처가 남아 있어야 자리를 알 수 있어 먼저 지운다.
    private static final List<Pattern> PATTERNS = List.of(
            Pattern.compile("(?:담당자|문의처|연락처)[ \\t]+" + NAME + "[ \\t]?" + TITLE),
            // 줄 처음이나 문의 표지 뒤의 "이름 직급"
            Pattern.compile("(?m)(?:(?<=^[ \\t" + BULLETS + "\\-*·]{0,6})|(?<=" + NAME_LABEL + "[ \\t]{1,3}))" + PERSON
                    + "[ \\t]?" + TITLE + "(?=[ \\t]*(?:$|[,.:：)\\]/|(\\[☎]|" + PHONE + "|" + EMAIL + "))"),
            // 직급이나 연락처 없이 이름만 적고 끝난 곳
            Pattern.compile("(?m)(?<=" + NAME_LABEL + "[ \\t]{1,3})" + PERSON + "(?=[ \\t]*(?:$|[,.)\\]/]))"),
            // 연락처 바로 앞의 말. 성 뒤 두 글자면 사이에 목록에 없는 직함이 있어도 이름까지 지운다. 한 번에 해야 지우고 남은 앞 낱말을
            // 다시 지우지 않는다.
            Pattern.compile("(?:" + FULL_NAME
                    + "(?: ?[가-힣]{2,5}){0,2}\\s?[(\\[,:/|\\-]?\\s?☎?\\s?(?:(?:(?i:tel)|전화|연락처) ?[.:]? ?)?"
                    + "|" + NAME + "(?:\\s?" + TITLE + ")?\\s*[(\\[,:/]?\\s*☎?\\s*)(?=" + PHONE + "|" + EMAIL + ")"),
            // '행정 주무관' 같은 직무 이름을 남기려고 성 뒤 두 글자만 본다.
            Pattern.compile("(?<![가-힣])" + SURNAME + "[가-힣]{2}\\s?주무관"),
            // 전화번호와 바로 뒤 괄호 속 말
            Pattern.compile(PHONE + "\\s*\\(\\s*" + NAME + "(?:\\s?" + TITLE + ")?\\s*\\)"),
            Pattern.compile(EMAIL),
            Pattern.compile(PHONE));

    // 제목처럼 짧은 칸에서 지우는 메일과 전화번호. 바로 앞의 '문의:' 같은 표지도 함께 지운다.
    private static final Pattern ADDRESS =
            Pattern.compile("(?:(?:문의처?|연락처|담당자|(?i:tel|e-?mail))\\s*[:：]?\\s*)?(?:" + EMAIL + "|" + PHONE + ")");
    private static final Pattern EMPTY_BRACKETS = Pattern.compile("[(\\[]\\s*[,/|·\\-]?\\s*[)\\]]");

    private static final Pattern LETTER = Pattern.compile("[\\p{L}\\p{N}]");

    private ContactRemover() {}

    /** 전각 글자와 이어진 공백을 고른 뒤 지운다. 돌려주는 글도 고른 모양이다. */
    public static String remove(String text) {
        String result = normalize(text);
        // 같은 줄 규칙이 표지를 지우기 전에 본다.
        result = erase(LINE_AFTER_ENGLISH_LABEL, result, "");
        result = erase(NAME_AFTER_LABEL_LINE, result, "");
        for (Pattern pattern : REST_OF_LINE) {
            result = erase(pattern, result, "");
        }
        result = erase(NAME_AFTER_WEAK_LABEL, result, "");
        result = erase(NAME_AFTER_CONTACT, result, "$1");
        for (Pattern pattern : PATTERNS) {
            result = erase(pattern, result, "");
        }
        return result;
    }

    // 지운 자리 앞뒤의 공백과 줄바꿈이 이어져 쌓이므로 지울 때마다 다시 줄인다. 그대로 두면 뒤의 "\\s*" 가 그 긴 공백에서 세제곱으로 느려진다.
    private static String erase(Pattern pattern, String text, String replacement) {
        return collapse(pattern.matcher(text).replaceAll(replacement));
    }

    private static String collapse(String text) {
        return LINE_BREAKS.matcher(SPACES.matcher(text).replaceAll(" ")).replaceAll("\n");
    }

    /**
     * 메일 주소와 전화번호만 지운다. 이름을 가려내는 규칙은 직무 이름까지 지울 수 있어 제목 같은 짧은 칸에는 쓰지 않는다. 지울 것이 없으면 받은 글
     * 그대로다.
     */
    static String removeAddresses(String text) {
        String normalized = normalize(text);
        if (!ADDRESS.matcher(normalized).find()) {
            return text;
        }
        String result = erase(ADDRESS, normalized, "");
        return erase(EMPTY_BRACKETS, result, "").strip();
    }

    /** 지울 것이 있는지. 전각 글자, 공백, 붙임표 모양만 다른 것은 세지 않는다. */
    public static boolean containsContact(String text) {
        return !remove(text).equals(normalize(text));
    }

    private static String normalize(String text) {
        String result = FULL_WIDTH
                .matcher(text)
                .replaceAll(match -> Matcher.quoteReplacement(
                        String.valueOf((char) (match.group().charAt(0) - 0xFEE0))));
        return DASHES.matcher(collapse(result)).replaceAll("-");
    }

    /** 글머리표와 부호 말고 남은 글이 있는지. */
    public static boolean hasText(String text) {
        return LETTER.matcher(text).find();
    }
}
