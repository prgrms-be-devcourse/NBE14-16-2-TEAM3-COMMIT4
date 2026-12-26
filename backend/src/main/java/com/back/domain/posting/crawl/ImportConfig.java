package com.back.domain.posting.crawl;

import java.net.InetAddress;
import java.util.Arrays;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
class ImportConfig {

    @Bean
    HostResolver hostResolver() {
        return host -> Arrays.asList(InetAddress.getAllByName(host));
    }
}
