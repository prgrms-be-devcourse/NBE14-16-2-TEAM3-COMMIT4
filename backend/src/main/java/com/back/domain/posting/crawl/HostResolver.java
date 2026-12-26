package com.back.domain.posting.crawl;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.List;

/** 호스트 이름이 가리키는 IP 를 묻는다. 테스트는 가짜로 바꿔 끼운다. */
@FunctionalInterface
public interface HostResolver {

    List<InetAddress> resolve(String host) throws UnknownHostException;
}
