package com.back.support;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;

/**
 * 스프링 전체를 띄우는 통합 테스트에 붙인다. test 프로필과 MySQL·Redis 컨테이너를 함께 쓴다.
 *
 * <p>main 을 거쳐 띄우므로 main 에서 정한 시간대가 테스트에도 적용된다.
 *
 * <p>같은 설정을 쓰는 테스트끼리는 스프링이 컨텍스트와 컨테이너를 재사용한다.
 */
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@SpringBootTest(useMainMethod = SpringBootTest.UseMainMethod.ALWAYS)
@ActiveProfiles("test")
@Import(TestcontainersConfiguration.class)
public @interface IntegrationTest {}
