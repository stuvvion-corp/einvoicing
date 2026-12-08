FROM eclipse-temurin:25-jdk AS build
WORKDIR /src
COPY . .
COPY --from=web /src/main/resources/static ./src/main/resources/static
RUN ./gradlew --no-daemon bootJar -x test

FROM eclipse-temurin:25-jre
RUN useradd -r -u 10001 spring
USER spring
WORKDIR /app
COPY --from=build /src/build/libs/einvoicing.jar app.jar
EXPOSE 8080
HEALTHCHECK --interval=30s --timeout=3s CMD wget -qO- http://127.0.0.1:8080/actuator/health || exit 1
ENTRYPOINT ["java","-XX:MaxRAMPercentage=75","-XX:+ExitOnOutOfMemoryError","-jar","app.jar"]
