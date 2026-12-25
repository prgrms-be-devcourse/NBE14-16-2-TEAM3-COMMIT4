package com.back.domain.posting.crawl;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class PostingSaverUrlTest {

    @Test
    @DisplayName("추적용 값만 빼고, 나머지 값과 '#' 뒤는 남긴다")
    void normalizes() {
        assertThat(PostingSaver.normalize(" HTTPS://Jobs.Example/careers?id=3&utm_source=x&fbclid=y#seoryu=a "))
                .contains("https://jobs.example/careers?id=3#seoryu=a");
    }

    @Test
    @DisplayName("한글은 %XX 와 punycode 로 바꿔 한 모양으로 저장하고, 이미 바꾼 것은 그대로 둔다")
    void encodesKorean() {
        String stored = "https://xn--3e0b707e.example/%EC%B1%84%EC%9A%A9/1";

        assertThat(PostingSaver.normalize("https://한국.example/채용/1")).contains(stored);
        assertThat(PostingSaver.normalize(stored)).contains(stored);
    }

    @Test
    @DisplayName("https 가 아니거나 700자를 넘거나 주소가 아니면 버린다")
    void rejects() {
        assertThat(PostingSaver.normalize("http://jobs.example/1")).isEmpty();
        assertThat(PostingSaver.normalize("javascript:alert(1)")).isEmpty();
        assertThat(PostingSaver.normalize("https://jobs.example/" + "a".repeat(700)))
                .isEmpty();
        assertThat(PostingSaver.normalize("https://jobs example/1")).isEmpty();
        assertThat(PostingSaver.normalize(null)).isEmpty();
    }
}
