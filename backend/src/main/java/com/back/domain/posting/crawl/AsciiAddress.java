package com.back.domain.posting.crawl;

import java.net.IDN;
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Pattern;

/** 한글 등이 그대로 든 주소를 요청하고 저장할 수 있는 ASCII 주소로 바꾼다. */
public final class AsciiAddress {

    private static final Pattern PERCENT_ENCODED = Pattern.compile("%[0-9A-Fa-f]{2}");

    private AsciiAddress() {}

    /** 호스트는 punycode, 나머지는 %XX 로 바꾼다. 이미 바뀐 것은 다시 바꾸지 않고 대문자로만 맞춘다. 바꿀 수 없으면 비어 있다. */
    public static Optional<String> of(String url) {
        // 짝이 없는 대리 문자는 toASCIIString 이 바꾸지 못한다.
        if (!StandardCharsets.UTF_8.newEncoder().canEncode(url)) {
            return Optional.empty();
        }
        try {
            URI uri = new URI(url.strip());
            // 스킴이 없는 주소는 요청할 수 없고, 호스트를 바꿔 다시 조립할 수도 없다.
            if (uri.getScheme() == null) {
                return Optional.empty();
            }
            String authority = uri.getRawAuthority();
            if (authority != null && !authority.chars().allMatch(c -> c < 128)) {
                uri = new URI(withAsciiHost(uri, authority));
            }
            return Optional.of(PERCENT_ENCODED
                    .matcher(uri.toASCIIString())
                    .replaceAll(match -> match.group().toUpperCase(Locale.ROOT)));
        } catch (URISyntaxException | IllegalArgumentException e) {
            return Optional.empty();
        }
    }

    // STD3 규칙은 바꾼 글자에서 / @ : 가 생겨 주소의 모양이 달라지는 것을 막는다.
    private static String withAsciiHost(URI uri, String authority) {
        int colon = authority.lastIndexOf(':');
        String host = colon < 0 ? authority : authority.substring(0, colon);
        String port = colon < 0 ? "" : authority.substring(colon);
        // 도메인은 253자까지다. 아주 긴 이름에는 IDN 이 IllegalArgumentException 이 아닌 예외를 던진다.
        if (host.length() > 253) {
            throw new IllegalArgumentException("호스트가 너무 길다");
        }
        StringBuilder result = new StringBuilder(uri.getScheme())
                .append("://")
                .append(IDN.toASCII(host, IDN.USE_STD3_ASCII_RULES))
                .append(port)
                .append(uri.getRawPath());
        if (uri.getRawQuery() != null) {
            result.append('?').append(uri.getRawQuery());
        }
        if (uri.getRawFragment() != null) {
            result.append('#').append(uri.getRawFragment());
        }
        return result.toString();
    }
}
