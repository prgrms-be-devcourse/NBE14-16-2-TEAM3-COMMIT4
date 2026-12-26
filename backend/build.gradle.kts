import net.ltgt.gradle.errorprone.errorprone

plugins {
    java
    id("org.springframework.boot") version "4.2.1"
    id("io.spring.dependency-management") version "1.1.7"
    id("com.diffplug.spotless") version "8.12.0"
    id("net.ltgt.errorprone") version "5.2.0"
}

group = "com.back"
version = "0.0.1-SNAPSHOT"

java {
    toolchain {
        languageVersion = JavaLanguageVersion.of(25)
    }
}

repositories {
    mavenCentral()
}

val querydslVersion = "7.8"
val springdocVersion = "3.3.0"
val jjwtVersion = "0.13.0"
val tikaVersion = "4.3.0"
val jsoupVersion = "1.24.1"
val crawlerCommonsVersion = "1.6"

dependencies {
    // 웹, DB, 보안
    implementation("org.springframework.boot:spring-boot-starter-webmvc")
    implementation("org.springframework.boot:spring-boot-starter-data-jpa")
    implementation("org.springframework.boot:spring-boot-starter-security")
    implementation("org.springframework.boot:spring-boot-starter-validation")
    implementation("org.springframework.boot:spring-boot-starter-flyway")
    implementation("org.springframework.boot:spring-boot-starter-data-redis")
    // 인증 메일 보내기 (SMTP)
    implementation("org.springframework.boot:spring-boot-starter-mail")
    // 서버 숫자를 모아 내놓는다 (Prometheus 가 읽고 Grafana 가 그린다)
    implementation("org.springframework.boot:spring-boot-starter-actuator")
    runtimeOnly("io.micrometer:micrometer-registry-prometheus")
    implementation("org.flywaydb:flyway-mysql")
    runtimeOnly("com.mysql:mysql-connector-j")

    // 공고 수집: HTML 읽기, robots.txt 해석
    implementation("org.jsoup:jsoup:$jsoupVersion")
    implementation("com.github.crawler-commons:crawler-commons:$crawlerCommonsVersion")
    // 사용자가 넣은 주소는 검사한 IP 로만 접속한다 (이름 풀이를 끼워 넣을 수 있는 HTTP 클라이언트)
    implementation("org.apache.httpcomponents.client5:httpclient5")

    // 로그인 토큰 (JWT)
    implementation("io.jsonwebtoken:jjwt-api:$jjwtVersion")
    runtimeOnly("io.jsonwebtoken:jjwt-impl:$jjwtVersion")
    runtimeOnly("io.jsonwebtoken:jjwt-jackson:$jjwtVersion")

    // QueryDSL (OpenFeign 판)
    implementation("io.github.openfeign.querydsl:querydsl-jpa:$querydslVersion")
    annotationProcessor("io.github.openfeign.querydsl:querydsl-apt:$querydslVersion:jpa")
    annotationProcessor("jakarta.persistence:jakarta.persistence-api")

    // API 문서 (Swagger UI)
    implementation("org.springdoc:springdoc-openapi-starter-webmvc-ui:$springdocVersion")

    // 올린 파일의 형식 검사와 글자 추출 (Apache Tika). 쓰는 형식의 모듈만 넣는다. OCR 모듈은 일부러 뺐다.
    implementation("org.apache.tika:tika-core:$tikaVersion")
    implementation("org.apache.tika:tika-parser-pdf-module:$tikaVersion")
    implementation("org.apache.tika:tika-parser-microsoft-module:$tikaVersion")
    implementation("org.apache.tika:tika-parser-html-module:$tikaVersion")
    // HTML 의 글자 인코딩(UTF-8, EUC-KR 등)을 알아낸다
    runtimeOnly("org.apache.tika:tika-encoding-detector-html:$tikaVersion")
    runtimeOnly("org.apache.tika:tika-encoding-detector-mojibuster:$tikaVersion")
    runtimeOnly("org.apache.tika:tika-ml-junkdetect:$tikaVersion")

    // Lombok
    compileOnly("org.projectlombok:lombok")
    annotationProcessor("org.projectlombok:lombok")
    testCompileOnly("org.projectlombok:lombok")
    testAnnotationProcessor("org.projectlombok:lombok")

    // 테스트
    testImplementation("org.springframework.boot:spring-boot-starter-webmvc-test")
    testImplementation("org.springframework.boot:spring-boot-starter-data-jpa-test")
    testImplementation("org.springframework.boot:spring-boot-starter-security-test")
    testImplementation("org.springframework.boot:spring-boot-starter-flyway-test")
    testImplementation("org.springframework.boot:spring-boot-starter-data-redis-test")
    // 테스트 DB 는 H2 대신 실제 MySQL 컨테이너 (H2 는 함수형 인덱스와 ngram 을 지원하지 않음)
    testImplementation("org.springframework.boot:spring-boot-testcontainers")
    testImplementation("org.testcontainers:testcontainers-junit-jupiter")
    testImplementation("org.testcontainers:testcontainers-mysql")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")

    // 정적 검사 (Error Prone): 컴파일할 때 흔한 버그 패턴을 잡는다
    errorprone("com.google.errorprone:error_prone_core:2.54.0")
}

// Error Prone 은 기본 규칙만 쓴다: ERROR 등급은 빌드를 막고, WARNING 등급은 경고만 남긴다.
// QueryDSL 이 만드는 Q 클래스 같은 생성 코드는 검사하지 않는다.
tasks.withType<JavaCompile>().configureEach {
    options.errorprone {
        disableWarningsInGeneratedCode = true
        excludedPaths = ".*/build/generated/.*"
    }
}

tasks.withType<Test> {
    useJUnitPlatform()
    // 기본 512MB 로는 전체 테스트에서 메모리가 모자란다
    maxHeapSize = "1g"
}

spotless {
    java {
        target("src/**/*.java")
        palantirJavaFormat()
        removeUnusedImports()
        trimTrailingWhitespace()
        endWithNewline()
    }
    kotlinGradle {
        target("*.gradle.kts")
        ktlint()
    }
}
