package com.back.domain.posting.crawl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

import java.time.Duration;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/** 지어낸 이름과 글만 쓴다. */
class ContactRemoverTest {

    @ParameterizedTest
    @ValueSource(
            strings = {
                "Recruiter:\nJane Doe\nExcel required",
                "Recruiter:\nDoe, Jane\nExcel required",
                "Recruiter:\nJane Doe <jane@sample.example>\nExcel required",
                "Your Recruiter:\n\n-\nJane Doe\nExcel required",
                "Hiring Manager:\nContact:\nJane Doe\nExcel required",
                "Hiring Manager:\n- Jane Doe\n- Excel required",
                "Hiring Manager\nJane Doe (jane@sample.example)\nExcel required",
                "Contact：\n\nJane A. Doe, Talent Team\nExcel required",
                "담당자:\n홍길동\nExcel required",
                "○ 채용 문의\n○ 인사팀 홍길동 주임\nExcel required",
                "담당자\r\n홍길동 (02-123-4567)\r\nExcel required",
                "담당자:\nJane Doe\nExcel required",
                "담당자:\nDoe, Jane\nExcel required",
                "담당자:\nJane Doe <jane@sample.example>\nExcel required",
                "담당자\r\n- Jane A. Doe (02-123-4567)\r\nExcel required"
            })
    @DisplayName("담당자 표지 다음 줄에 적힌 이름도 지우고 그 뒤 요건은 남긴다")
    void nameOnTheNextLineIsRemoved(String text) {
        assertThat(ContactRemover.remove(text)).contains("Excel required").doesNotContain("Jane", "Doe", "홍길동");
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "채용팀 홍길동 jobs @ sample.co.kr",
                "채용팀 홍길동 jobs@ sample.co.kr",
                "채용팀 홍길동 jobs ＠  sample.co.kr",
                "채용팀 홍길동 jobs ( at ) sample.co.kr",
                "jobs @ sample.co.kr 홍길동"
            })
    @DisplayName("@ 와 (at) 앞뒤를 띄어 적은 메일과 옆의 이름을 지운다")
    void spacedEmailIsRemoved(String text) {
        assertThat(ContactRemover.remove(text)).doesNotContain("홍길동", "jobs", "sample");
        assertThat(ContactRemover.containsContact(text)).isTrue();
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "채용팀 홍길동 jobs\n@ sample.co.kr",
                "채용팀 홍길동 jobs @\nsample.co.kr",
                "채용팀 홍길동 jobs \r\n @ \r\n sample.co.kr"
            })
    @DisplayName("@ 앞뒤에 줄바꿈이 하나 낀 메일과 옆의 이름을 지운다")
    void emailBrokenAroundAtIsRemoved(String text) {
        assertThat(ContactRemover.remove(text)).doesNotContain("홍길동", "jobs", "sample");
        assertThat(ContactRemover.containsContact(text)).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {"C @ 2.0 이상", "Python @ 3.11", "Node@18.2 경험", "Java\n@ 17.0 이상"})
    @DisplayName("마지막 점 뒤가 영문 두 글자가 아니면 메일이 아니라 버전이다")
    void versionAfterAtStays(String text) {
        assertThat(ContactRemover.remove(text)).isEqualTo(text);
        assertThat(ContactRemover.containsContact(text)).isFalse();
    }

    @ParameterizedTest
    @ValueSource(strings = {"문의 010-1234-5678\n홍길동", "담당:\n홍길동\n엑셀 가능자"})
    @DisplayName("연락처나 '담당:' 다음 줄에 혼자 적힌 이름도 지운다")
    void nameAloneOnTheNextLineIsRemoved(String text) {
        assertThat(ContactRemover.remove(text)).doesNotContain("홍길동", "1234");
    }

    @Test
    @DisplayName("영어 표지와 같은 줄의 담당자 이름과 이메일, 전화번호는 지운다")
    void nameOnTheSameLineAsAnEnglishLabelIsRemoved() {
        assertThat(ContactRemover.remove("Office manager wanted\nRecruiter: Jane Doe\nHiring Manager : John Roe\n"
                        + "Contact：Mary Major, +82 10-1234-5678\nSend to jane@sample.example\nExcel required"))
                .contains("Office manager wanted", "Excel required")
                .doesNotContain("Jane", "John", "Mary", "1234", "@");
    }

    @Test
    @DisplayName("영어 표지만 있는 줄 다음의 한 줄은 요건이어도 지우고, 그 다음 줄부터는 남긴다")
    void onlyOneLineAfterAnEnglishLabelIsRemoved() {
        assertThat(ContactRemover.remove("Contact:\n- SQL / Python\n- Excel required"))
                .doesNotContain("SQL", "Python")
                .contains("- Excel required");
    }

    @ParameterizedTest
    @CsvSource(
            delimiter = ';',
            value = {
                "담당: 홍길동; 홍길동",
                "담당 : 홍길동에게 자격증 제출; 홍길동",
                "채용담당 이영수; 이영수",
                "채용 담당: 이영수; 이영수",
                "담당자(홍길동); 홍길동",
                "담당자명: 홍길동; 홍길동",
                "성명: 홍길동; 홍길동",
                "인사팀 김영희 연구원 02-123-4567; 김영희",
                "김영희 책임 (hong@inst.or.kr); 김영희",
                "김영희 수석 연구원 02-123-4567; 김영희",
                "02-123-4567 박철수; 박철수",
                "02-123-4567 (박철수 연구원); 박철수",
                "hong@inst.or.kr / 박철수 교수; 박철수",
                "hong(at)inst.or.kr; hong",
                "hong [AT] inst.or.kr; hong",
                "hong＠inst.or.kr; hong",
                "0505-123-4567; 123",
                "02-123-4567 담당 홍길동; 홍길동",
                "02-123-4567(담당 최민수); 최민수",
                "02-123-4567 담당자 홍길동; 홍길동",
                "０２－１２３－４５６７; 4567",
                "０２－１２３－４５６７; ４５６７"
            })
    @DisplayName("여러 모양의 담당자 이름과 연락처를 지운다")
    void otherShapesAreRemoved(String text, String secret) {
        assertThat(ContactRemover.remove("Excel required\n" + text))
                .contains("Excel required")
                .doesNotContain(secret);
        assertThat(ContactRemover.containsContact(text)).isTrue();
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "담당 업무: 회계 결산",
                "담당업무: 홍보 기획",
                "담당: 회계 결산",
                "담당(홍보) 업무 보조",
                "담당자 우대",
                "유사 업무 담당자 우대",
                "채용 담당 경력 우대",
                "채용담당 업무 경험",
                "인사 담당자 전공자 우대",
                "작성명: 홍길동전",
                "전산직 담당 조리 업무",
                "02-123-4567 장애인 우대",
                "Kubernetes (at) scale",
                "채용담당: Java Spring 개발 경력 3년 이상",
                "채용 담당: 회계 결산 경력자 우대",
                "행정 주무관 경력 우대",
                "전산 주무관 경력 우대",
                "보안 주무관 경력 우대",
                "02-123-4567 담당 업무 안내"
            })
    @DisplayName("담당 업무 같은 요건 문장은 지우지 않는다")
    void requirementsThatLookSimilarStay(String text) {
        String kept = text.replace("02-123-4567", "").strip();
        for (String word : kept.split(" +")) {
            assertThat(ContactRemover.remove(text)).contains(word);
        }
    }

    @ParameterizedTest
    @ValueSource(
            strings = {"담당자: 홍길동 및 김영희", "문의: 홍길동 및 김영희", "담당자(홍길동) 연락처: 김영희", "담당자: 홍길동, 김영희 및 박철수", "담당: 홍길동 및 김영희"})
    @DisplayName("표지 하나에 이름이 여럿이어도 모두 지운다")
    void everyNameAfterALabelIsRemoved(String text) {
        assertThat(ContactRemover.remove(text)).doesNotContain("홍길동", "김영희", "박철수");
    }

    @Test
    @DisplayName("국제 번호 뒤에 다른 번호가 이어져도 조각이 남지 않는다")
    void longInternationalNumberLeavesNothing() {
        assertThat(ContactRemover.hasText(ContactRemover.remove("+82 10 1234 5678 010-0000-0000")))
                .isFalse();
    }

    @Test
    @DisplayName("전각 ASCII 만 반각으로 바꾸고 위첨자, 원문자, 단위 글자는 그대로 둔다")
    void onlyFullWidthAsciiIsNormalized() {
        String text = "면적 10² ㎡ ① Ⅱ급 ½ 이상";
        assertThat(ContactRemover.remove(text)).isEqualTo(text);
        assertThat(ContactRemover.containsContact(text)).isFalse();
        assertThat(ContactRemover.remove("Ｊａｖａ　８　이상")).isEqualTo("Java 8 이상");
    }

    @Test
    @DisplayName("공백과 글이 아주 길어도 금방 끝난다")
    void longTextIsFast() {
        String[] texts = {
            "가나" + " ".repeat(100_000) + "다",
            "가나" + "\n".repeat(100_000) + "다",
            "가나" + " \r\n\t\u00a0\u3000".repeat(20_000) + "다",
            "담당자" + " \n".repeat(50_000) + "다",
            "지원 자격을 갖춘 사람을 뽑습니다.\n".repeat(3_000),
            "a".repeat(50_000),
            "1".repeat(50_000),
            "+1" + "-".repeat(50_000),
            "- ".repeat(25_000),
            "a @ ".repeat(25_000),
            "a".repeat(100_000) + " @ ",
            "a\n@\n".repeat(25_000),
            "a@" + "b.".repeat(50_000) + "1"
        };
        for (String text : texts) {
            assertTimeoutPreemptively(Duration.ofSeconds(3), () -> ContactRemover.remove(text));
        }
    }

    @Test
    @DisplayName("같은 모양이 수천 번 이어지는 본문도 스택이 넘치지 않고 지운다")
    void longRepeatsDoNotOverflow() {
        String[] texts = {
            "Contact:\n" + "•\n".repeat(5_000) + "Jane Doe\nExcel required",
            "Contact:\n" + "*\n·\n".repeat(3_000) + "Jane Doe\nExcel required",
            "Contact:\n".repeat(2_500) + "Jane Doe\nExcel required",
            "담당: " + "홍길동,".repeat(5_000) + "\nExcel required",
            "문의: " + "가".repeat(20_000) + "\nExcel required",
            "담당자:\nJane Doe" + " jane@sample.example".repeat(1_000) + "\nExcel required"
        };
        for (String text : texts) {
            String removed = assertTimeoutPreemptively(Duration.ofSeconds(3), () -> ContactRemover.remove(text));
            assertThat(removed).contains("Excel required").doesNotContain("Jane", "홍길동", "가가");
        }
        // 지운 자리에 공백이 쌓이던 모양. 이름 뒤에 다른 말이 붙은 줄은 이름을 지우지 못해 시간만 본다.
        String[] piling = {
            "담당자:\nJane Doe " + "문의\n".repeat(6_600) + "Excel required",
            "담당자:\nJane Doe 문의\n".repeat(1_100) + "Excel required"
        };
        for (String text : piling) {
            assertTimeoutPreemptively(Duration.ofSeconds(3), () -> ContactRemover.remove(text));
        }
    }

    @Test
    @DisplayName("지운 자리에 공백과 줄바꿈이 쌓이는 글도 금방 끝난다")
    void removalsDoNotPileUpSpaces() {
        String[] units = {
            "문의\n",
            "Jane Doe 문의\n",
            "문의 ",
            "홍길동\n",
            "010-1234-5678\n",
            "010-1234-5678 ",
            "jane@sample.example\n",
            "Recruiter: Jane\n",
            "담당: 홍길동\n",
            "문의: 홍길동 • ",
            "홍길동 팀장\n",
            "김철수 주무관 ",
            "- 문의\n\n"
        };
        for (String unit : units) {
            String text = "담당자:\nJane Doe " + unit.repeat(20_000 / unit.length());
            assertTimeoutPreemptively(Duration.ofSeconds(3), () -> ContactRemover.remove(text), unit);
        }
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "회계 담당자\n전산회계",
                "○ 시설 담당자\n- 전기기사",
                "총무 담당자\n정규직",
                "customer contact\nJava Spring",
                "문의:\n지원 자격: 엑셀 사용",
                "문의:\n신입 가능",
                "담당자:\n신입",
                "담당자\n전공 무관",
                "담당자:\nSQL / Python",
                "담당자:\nExcel 가능자",
                "담당자:\nJava Spring 우대",
                "담당자:\nExperience with Spring Boot",
                "회계 담당자\nMicrosoft Excel"
            })
    @DisplayName("표지 다음 줄이 이름이 아니면 남긴다")
    void requirementAfterALabelStays(String text) {
        assertThat(ContactRemover.remove(text)).contains(text.substring(text.indexOf('\n') + 1));
    }
}
