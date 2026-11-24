# syntax=docker/dockerfile:1.7
# ---- build ----
ARG MAVEN_IMAGE=docker.io/library/maven:3.9-eclipse-temurin-21@sha256:99e61abcff91a9b1333463bd8451fb18495d6eba9250ac66a338b518f8278320
ARG JRE_IMAGE=docker.io/library/eclipse-temurin:21-jre-alpine@sha256:5d7689f47d670aca766b9503a70bccc2d73b4eb9221ae8f714ae958313c4ce70
FROM ${MAVEN_IMAGE} AS build
WORKDIR /src
COPY pom.xml .
RUN --mount=type=cache,target=/root/.m2 mvn -q -B dependency:go-offline
COPY src ./src
RUN --mount=type=cache,target=/root/.m2 mvn -q -B package -DskipTests \
 && java -Djarmode=tools -jar target/pulse-server.jar extract --layers --launcher --destination /extracted

# ---- runtime ----
FROM ${JRE_IMAGE}
ARG PULSE_VERSION=local
LABEL org.opencontainers.image.title="pulse-server" \
      org.opencontainers.image.version="${PULSE_VERSION}" \
      org.opencontainers.image.licenses="LicenseRef-Proprietary"
RUN addgroup -S pulse && adduser -S -G pulse pulse
WORKDIR /app
COPY --from=build /extracted/dependencies/ ./
COPY --from=build /extracted/spring-boot-loader/ ./
COPY --from=build /extracted/snapshot-dependencies/ ./
COPY --from=build /extracted/application/ ./
USER pulse
EXPOSE 8080
ENV PULSE_VERSION=${PULSE_VERSION} \
    JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=75 -XX:+ExitOnOutOfMemoryError" \
    LOG_FORMAT=ecs
HEALTHCHECK --interval=15s --timeout=3s --start-period=60s --retries=3 \
  CMD wget -qO- http://127.0.0.1:8080/actuator/health/liveness >/dev/null || exit 1
# PULSE_ROLES selects which components run: api, scheduler, worker, incident, notifier, maintenance
ENTRYPOINT ["java", "org.springframework.boot.loader.launch.JarLauncher"]
