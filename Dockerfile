# syntax=docker/dockerfile:1
FROM maven:3.9.9-eclipse-temurin-21 AS build
ARG SERVICE
# Uncapped, every parallel Maven build sizes its heap to a quarter of the Docker VM.
ARG MAVEN_OPTS="-Xmx512m -XX:+UseSerialGC -XX:TieredStopAtLevel=1"
ENV MAVEN_OPTS=${MAVEN_OPTS}
WORKDIR /workspace
COPY ${SERVICE}/pom.xml ./pom.xml
RUN --mount=type=cache,target=/root/.m2 mvn -B -ntp dependency:go-offline
COPY ${SERVICE}/src ./src
# Runtime packaging is separate from the repository's test suite.
RUN --mount=type=cache,target=/root/.m2 mvn -B -ntp -Dmaven.test.skip=true package && cp target/*.jar /app.jar

FROM eclipse-temurin:21-jre-jammy
RUN apt-get update && apt-get install -y --no-install-recommends curl && rm -rf /var/lib/apt/lists/* \
    && useradd --create-home --uid 10001 app
WORKDIR /app
# /app/.local: empty mount point so a named volume there (ai-agent RPD counter) is owned by app.
RUN mkdir -p /app/logs /app/.local && chown -R app:app /app
COPY --from=build --chown=app:app /app.jar ./app.jar
USER app
ENTRYPOINT ["java", "-jar", "/app/app.jar"]
