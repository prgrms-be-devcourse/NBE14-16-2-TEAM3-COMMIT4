package com.back.domain.posting.crawl;

import java.net.Inet4Address;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.util.List;

/**
 * 사용자가 넣은 주소를 서버가 불러도 되는지 본다.
 *
 * <p>접속할 때 DNS 를 다시 묻는 것은 https 만 받는 것으로 막는다. 그 사이에 안쪽 IP 로 바뀌어도 인증서 이름이 맞지 않아 HTTP 요청은
 * 나가지 않는다.
 */
public class PublicAddress {

    private final HostResolver resolver;

    public PublicAddress(HostResolver resolver) {
        this.resolver = resolver;
    }

    /** 주소의 모양. https, 443, userinfo 없음, IP 를 직접 쓰지 않음. DNS 는 묻지 않는다. */
    public static boolean isAllowedForm(URI uri) {
        String host = uri.getHost();
        if (!"https".equalsIgnoreCase(uri.getScheme())
                || host == null
                || uri.getRawUserInfo() != null
                || (uri.getPort() != -1 && uri.getPort() != 443)) {
            return false;
        }
        // 이름은 점이 있고 마지막 마디가 글자로 시작한다. IPv4, IPv6, localhost 는 여기서 걸린다.
        int lastDot = host.lastIndexOf('.');
        return lastDot > 0 && lastDot < host.length() - 1 && Character.isLetter(host.charAt(lastDot + 1));
    }

    /** 모양이 맞고 이름이 가리키는 IP 가 모두 바깥 주소다. */
    public boolean allows(URI uri) {
        if (!isAllowedForm(uri)) {
            return false;
        }
        try {
            List<InetAddress> addresses = resolver.resolve(uri.getHost());
            return !addresses.isEmpty() && addresses.stream().allMatch(PublicAddress::isPublic);
        } catch (UnknownHostException e) {
            return false;
        }
    }

    private static boolean isPublic(InetAddress address) {
        if (address.isAnyLocalAddress()
                || address.isLoopbackAddress()
                || address.isLinkLocalAddress()
                || address.isSiteLocalAddress()
                || address.isMulticastAddress()) {
            return false;
        }
        byte[] bytes = address.getAddress();
        int first = bytes[0] & 0xff;
        int second = bytes[1] & 0xff;
        if (address instanceof Inet4Address) {
            boolean carrierNat = first == 100 && second >= 64 && second <= 127;
            boolean protocol = first == 192 && second == 0 && bytes[2] == 0;
            boolean benchmark = first == 198 && (second == 18 || second == 19);
            return !(first == 0 || carrierNat || protocol || benchmark || first >= 240);
        }
        boolean uniqueLocal = (first & 0xfe) == 0xfc;
        // 안쪽 IPv4 를 감쌀 수 있는 대역: NAT64, 6to4, Teredo
        boolean nat64 = first == 0 && second == 0x64 && (bytes[2] & 0xff) == 0xff && (bytes[3] & 0xff) == 0x9b;
        boolean sixToFour = first == 0x20 && second == 0x02;
        boolean teredo = first == 0x20 && second == 0x01 && bytes[2] == 0 && bytes[3] == 0;
        boolean compatible = address instanceof Inet6Address v6 && v6.isIPv4CompatibleAddress();
        return !(uniqueLocal || nat64 || sixToFour || teredo || compatible);
    }
}
