package com.back.domain.posting.crawl;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

class ImportPolicyTest {

    private final ImportPolicy policy =
            new ImportPolicy(new PostingImportProperties(30, List.of("banned.example", "jobs.terms.example")));

    @ParameterizedTest
    @ValueSource(
            strings = {
                "banned.example",
                "www.banned.example",
                "a.b.BANNED.example",
                "banned.example.",
                "jobs.terms.example"
            })
    @DisplayName("금지를 적은 호스트와 그 하위 주소는 읽지 않는다")
    void blockedHosts(String host) {
        assertThat(policy.allowsHost(host)).isFalse();
    }

    @ParameterizedTest
    @ValueSource(strings = {"notbanned.example", "banned.example.org", "terms.example", "jobs.example"})
    @DisplayName("이름만 비슷한 호스트와 상위 주소는 막지 않는다")
    void otherHosts(String host) {
        assertThat(policy.allowsHost(host)).isTrue();
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = "회사 소개 글")
    @DisplayName("채용 공고 정보(JSON-LD)가 있으면 본문과 상관없이 공고다")
    void structured(String description) {
        assertThat(policy.isJobPosting(page(description, true))).isTrue();
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "주요업무 그리고 자격요건",
                "담당 업무 / 우대 사항",
                "지원자격, 우대",
                "Responsibilities and Requirements",
                "QUALIFICATIONS 담당업무"
            })
    @DisplayName("공고 정보가 없으면 서로 다른 공고 낱말이 2개 이상이어야 공고다. 빈칸과 대소문자는 가리지 않는다")
    void twoWords(String description) {
        assertThat(policy.isJobPosting(page(description, false))).isTrue();
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"회사 소개 글", "우대 혜택 안내", "자격요건 자격요건"})
    @DisplayName("낱말이 없거나 하나뿐이면 공고가 아니다. 같은 낱말은 한 번만 센다")
    void notEnough(String description) {
        assertThat(policy.isJobPosting(page(description, false))).isFalse();
    }

    private static PageContent page(String description, boolean structured) {
        return new PageContent(null, "제목", null, description, structured);
    }
}
