# syntax=docker/dockerfile:1.7
# JDK como argumento de build:  docker build --build-arg JAVA_VERSION=25 .
ARG JAVA_VERSION=25
# ---- build ----
FROM --platform=$BUILDPLATFORM eclipse-temurin:${JAVA_VERSION}-jdk AS build
# La imagen base define ENV JAVA_VERSION=jdk-<versión completa>; el build de Gradle espera un número.
ARG JAVA_VERSION
ENV JAVA_VERSION=${JAVA_VERSION}
WORKDIR /src
COPY gradlew settings.gradle.kts build.gradle.kts ./
COPY gradle gradle
RUN chmod +x gradlew
# Capa de dependencias cacheable
RUN --mount=type=cache,target=/root/.gradle ./gradlew --no-daemon -q dependencies > /dev/null || true
COPY src src
RUN --mount=type=cache,target=/root/.gradle ./gradlew --no-daemon bootJar -x test \
 && java -Djarmode=tools -jar build/libs/einvoicing.jar extract --layers --launcher --destination /extracted

# ---- runtime ----
FROM eclipse-temurin:${JAVA_VERSION}-jre
RUN apt-get update && apt-get install -y --no-install-recommends \
    curl tini \
    libnss3 libnspr4 libatk1.0-0 libatk-bridge2.0-0 libcups2 libdrm2 \
    libxkbcommon0 libxcomposite1 libxdamage1 libxfixes3 libxrandr2 \
    libgbm1 libasound2t64 libpango-1.0-0 libcairo2 \
 && rm -rf /var/lib/apt/lists/* \
 && groupadd --system --gid 10001 app && useradd --system --uid 10001 --gid app --create-home app

WORKDIR /app
COPY --from=build --chown=app:app /extracted/dependencies/ ./
COPY --from=build --chown=app:app /extracted/spring-boot-loader/ ./
COPY --from=build --chown=app:app /extracted/snapshot-dependencies/ ./
COPY --from=build --chown=app:app /extracted/application/ ./

# Descargar binario de Chromium para Playwright en el home del usuario 'app'
USER 10001:10001
RUN java -cp "BOOT-INF/classes:BOOT-INF/lib/*" com.microsoft.playwright.CLI install chromium

EXPOSE 8080
HEALTHCHECK --interval=30s --timeout=3s --start-period=60s CMD curl -fsS http://127.0.0.1:8080/actuator/health || exit 1
ENTRYPOINT ["/usr/bin/tini","--","java","-XX:MaxRAMPercentage=75","-XX:+ExitOnOutOfMemoryError","org.springframework.boot.loader.launch.JarLauncher"]