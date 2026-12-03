# syntax=docker/dockerfile:1
FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /src
COPY pom.xml .
# The cache mount keeps downloaded dependencies between builds
RUN --mount=type=cache,target=/root/.m2 mvn -q -B dependency:go-offline
COPY src ./src
RUN --mount=type=cache,target=/root/.m2 mvn -q -B package -DskipTests \
    && java -Djarmode=tools -jar target/snapsort-backend-*.jar extract --layers --launcher --destination /app

FROM eclipse-temurin:21-jre
RUN groupadd --system snapsort && useradd --system --gid snapsort snapsort \
    && mkdir -p /data/images && chown snapsort:snapsort /data/images
WORKDIR /app
# Layers that change least go first, so code changes rebuild only the last layer
COPY --from=build /app/dependencies/ ./
COPY --from=build /app/spring-boot-loader/ ./
COPY --from=build /app/snapshot-dependencies/ ./
COPY --from=build /app/application/ ./
USER snapsort
EXPOSE 8080
ENV JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=75"
HEALTHCHECK --interval=10s --timeout=5s --start-period=60s --retries=10 \
    CMD curl -fsS http://localhost:8080/actuator/health/readiness || exit 1
ENTRYPOINT ["java", "org.springframework.boot.loader.launch.JarLauncher"]
