package com.back.domain.posting.crawl;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class PublicAddressTest {

    @ParameterizedTest
    @ValueSource(
            strings = {
                "http://jobs.example/1",
                "https://jobs.example:8443/1",
                "https://user@jobs.example/1",
                "https://127.0.0.1/1",
                "https://10.0.0.1/1",
                "https://[::1]/1",
                "https://2130706433/1",
                "https://0x7f000001/1",
                "https://127.1/1",
                "https://localhost/1",
                "https:/1",
                "ftp://jobs.example/1"
            })
    @DisplayName("https 443 의 이름 주소가 아니면 모양에서 거절한다")
    void rejectsForm(String url) {
        assertThat(PublicAddress.isAllowedForm(URI.create(url))).isFalse();
    }

    @Test
    @DisplayName("이름 주소의 https 는 받는다")
    void acceptsForm() {
        assertThat(PublicAddress.isAllowedForm(URI.create("https://jobs.example/1")))
                .isTrue();
        assertThat(PublicAddress.isAllowedForm(URI.create("https://jobs.example:443/1")))
                .isTrue();
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "127.0.0.1",
                "0.0.0.0",
                "0.1.2.3",
                "10.1.2.3",
                "100.64.0.1",
                "100.127.255.254",
                "169.254.169.254",
                "172.16.0.1",
                "192.168.0.1",
                "192.0.0.1",
                "198.18.0.1",
                "224.0.0.1",
                "255.255.255.255",
                "::1",
                "::",
                "fe80::1",
                "fc00::1",
                "fd12::1",
                "ff02::1",
                "64:ff9b::a00:1",
                "2002:7f00:1::"
            })
    @DisplayName("이름이 안쪽 IP 로 풀리면 거절한다")
    void rejectsInternal(String ip) {
        assertThat(resolvingTo(ip).allows(URI.create("https://jobs.example/1"))).isFalse();
    }

    @Test
    @DisplayName("IP 가 하나라도 안쪽이면 거절하고, 모두 바깥이면 받는다")
    void allOfTheAddressesMustBePublic() {
        URI uri = URI.create("https://jobs.example/1");

        assertThat(resolvingTo("93.184.216.34", "10.0.0.1").allows(uri)).isFalse();
        assertThat(resolvingTo("93.184.216.34", "2606:4700::1111").allows(uri)).isTrue();
    }

    @Test
    @DisplayName("풀리지 않는 이름은 거절한다")
    void rejectsUnknown() {
        PublicAddress address = new PublicAddress(host -> {
            throw new UnknownHostException(host);
        });

        assertThat(address.allows(URI.create("https://jobs.example/1"))).isFalse();
    }

    @Test
    @DisplayName("모양이 틀리면 DNS 를 묻지 않는다")
    void doesNotResolveBadForm() {
        List<String> asked = new ArrayList<>();
        PublicAddress address = new PublicAddress(host -> {
            asked.add(host);
            return List.of();
        });

        address.allows(URI.create("http://jobs.example/1"));

        assertThat(asked).isEmpty();
    }

    private static PublicAddress resolvingTo(String... ips) {
        return new PublicAddress(host -> {
            List<InetAddress> addresses = new ArrayList<>();
            for (String ip : ips) {
                // 글자 IP 는 DNS 를 묻지 않는다.
                addresses.add(InetAddress.getByName(ip));
            }
            return addresses;
        });
    }
}
