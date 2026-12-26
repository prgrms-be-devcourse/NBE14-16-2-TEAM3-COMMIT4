package com.back.domain.posting.crawl;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class AsciiAddressTest {

    @Test
    @DisplayName("이미 인코딩된 %xx 는 대문자로 맞춰 한 주소로 본다")
    void percentEncodingIsUpperCased() {
        assertThat(AsciiAddress.of("https://sample.example/%ec%b1%84%Ec%9a%a9/1?q=%2f#%ab"))
                .contains("https://sample.example/%EC%B1%84%EC%9A%A9/1?q=%2F#%AB");
        assertThat(AsciiAddress.of("https://sample.example/abc/Def")).contains("https://sample.example/abc/Def");
    }
}
