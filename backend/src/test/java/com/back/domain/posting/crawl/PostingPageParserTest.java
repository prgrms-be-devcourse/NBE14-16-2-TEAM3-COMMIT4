package com.back.domain.posting.crawl;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import org.jsoup.Jsoup;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class PostingPageParserTest {

    @Test
    @DisplayName("JSON-LD JobPosting 에서 회사, 제목, 마감일, 본문을 읽는다")
    void jsonLd() {
        PageContent content = parse("""
                <html><head><title>다른 제목</title>
                <script type="application/ld+json">
                {"@context":"https://schema.org","@type":"JobPosting","title":" 백엔드 개발자 ",
                 "hiringOrganization":{"@type":"Organization","name":"지어낸상사"},
                 "validThrough":"2027-01-15T23:59:00+09:00",
                 "description":"<p>주요업무</p><ul><li>API  만들기</li></ul>"}
                </script></head><body><p>광고 글</p></body></html>
                """);

        assertThat(content)
                .isEqualTo(new PageContent("지어낸상사", "백엔드 개발자", LocalDate.of(2027, 1, 15), "주요업무\n- API 만들기", true));
    }

    @Test
    @DisplayName("배열과 @graph 안의 JobPosting 도 찾고, 틀린 JSON 과 날짜는 넘어간다")
    void nested() {
        PageContent content = parse("""
                <script type="application/ld+json">{틀린 json</script>
                <script type="application/ld+json">
                [{"@type":"Organization","name":"x"},
                 {"@graph":[{"@type":["JobPosting"],"title":"데이터 분석가",
                             "hiringOrganization":"지어낸연구소","validThrough":"곧"}]}]
                </script><main><p>본문 글</p></main>
                """);

        assertThat(content).isEqualTo(new PageContent("지어낸연구소", "데이터 분석가", null, "본문 글", true));
    }

    @Test
    @DisplayName("JSON-LD 가 없으면 og 태그와 제목 태그, 본문 영역에서 읽고 메뉴와 스크립트는 뺀다")
    void tags() {
        PageContent content = parse("""
                <html><head><title>창 제목</title>
                <meta property="og:title" content="프론트 개발자">
                <meta property="og:site_name" content="지어낸회사"></head>
                <body><header>머리</header><nav>메뉴</nav>
                <div>자격요건 React</div><script>var a;</script><footer>바닥</footer></body></html>
                """);

        assertThat(content).isEqualTo(new PageContent("지어낸회사", "프론트 개발자", null, "자격요건 React", false));
        assertThat(parse("<title> 창 제목 </title>").title()).isEqualTo("창 제목");
        assertThat(parse("<h1>큰 제목</h1>").title()).isEqualTo("큰 제목");
    }

    @Test
    @DisplayName("문단, 목록, 줄바꿈, 표의 경계는 줄로 남겨 담당자 표지 뒤의 요건이 함께 지워지지 않는다")
    void keepsBlockLines() {
        String html = "<p>Recruiter: Jane Doe</p><ul><li>자격요건 React</li></ul>우대사항<br>SQL 가능자"
                + "<table><tr><td>근무지</td><td>서울</td></tr></table>";

        String description = parse("<main>" + html + "</main>").description();

        assertThat(description).isEqualTo("Recruiter: Jane Doe\n- 자격요건 React\n우대사항\nSQL 가능자\n근무지 서울");
        assertThat(ContactRemover.remove(description))
                .contains("React", "SQL 가능자")
                .doesNotContain("Jane");
    }

    @Test
    @DisplayName("JSON-LD 본문이 태그 없는 글이면 적힌 줄바꿈을 남긴다")
    void keepsPlainTextLines() {
        PageContent content = parse("""
                <script type="application/ld+json">
                {"@type":"JobPosting","title":"개발자","description":"Recruiter: Jane Doe\\n\\n자격요건  React"}
                </script>
                """);

        assertThat(content.description()).isEqualTo("Recruiter: Jane Doe\n자격요건 React");
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "<p>담당:</p><p>홍길동</p>",
                "<p>문의 010-1234-5678</p><p>홍길동</p>",
                "<table><tr><td>담당자</td><td>홍길동</td></tr></table>",
                "<dl><dt>담당자</dt><dd>홍길동</dd></dl>",
                "<dl><dt>Recruiter</dt><dd>Jane Doe</dd></dl>"
            })
    @DisplayName("표지와 이름이 다른 칸이나 줄에 있어도 AI 에 보내는 글에서 지운다")
    void namesAcrossBlocksAreRemoved(String html) {
        assertThat(ContactRemover.remove(parse(html + "<p>엑셀 가능자</p>").description()))
                .contains("엑셀 가능자")
                .doesNotContain("홍길동", "Jane", "1234");
    }

    @Test
    @DisplayName("없는 값은 null 이고 긴 값은 칸에 맞게 자른다")
    void emptyAndLong() {
        assertThat(parse("<body></body>")).isEqualTo(new PageContent(null, null, null, null, false));

        PageContent content =
                parse("<meta property='og:title' content='%s'><meta property='og:site_name' content='%s'>%s"
                        .formatted("제".repeat(300), "회".repeat(150), "글".repeat(30_000)));

        assertThat(content.title()).hasSize(200);
        assertThat(content.companyName()).hasSize(100);
        assertThat(content.description()).hasSize(20_000);
    }

    private static PageContent parse(String html) {
        return PostingPageParser.parse(Jsoup.parse(html));
    }
}
