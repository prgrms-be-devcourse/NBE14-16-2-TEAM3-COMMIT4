# 배포용 백엔드 이미지. 만들고 켜는 법은 deploy/README.md
FROM eclipse-temurin:25-jdk AS build
WORKDIR /src
# Gradle 과 라이브러리 정보를 먼저 받아 둔다. 라이브러리 파일은 아래 bootJar 에서 받는다.
COPY gradlew settings.gradle.kts build.gradle.kts ./
COPY gradle gradle
RUN ./gradlew --no-daemon dependencies --configuration runtimeClasspath > /dev/null
COPY src/main src/main
RUN ./gradlew --no-daemon bootJar

FROM eclipse-temurin:25-jre
# 볼륨을 처음 붙일 때 이 폴더의 주인(app)이 그대로 따라온다
RUN useradd --uid 10001 --no-create-home --shell /usr/sbin/nologin app \
    && install -d -o app -g app /data/files
WORKDIR /app
COPY --from=build /src/build/libs/*.jar app.jar
# 빠지면 기본값인 local 로 켜져 개발용 토큰 API 가 열린다. 그래서 이미지에 넣어 둔다.
ENV SPRING_PROFILES_ACTIVE=prod
USER app
EXPOSE 8080
# 셸을 거치지 않아야 종료 신호를 자바가 바로 받는다
ENTRYPOINT ["java", "-jar", "app.jar"]
