package com.back.domain.posting.crawl;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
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
