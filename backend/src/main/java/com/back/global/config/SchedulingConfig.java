package com.back.global.config;

import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.scheduling.annotation.EnableScheduling;

/** 정해진 시간마다 도는 작업(@Scheduled)을 켠다. 테스트 도중에 저절로 돌지 않게 test 프로필에서는 끈다. */
@Configuration
@EnableScheduling
@Profile("!test")
public class SchedulingConfig {}
