# Build: compiles and packages the jar (tests run in the pipeline, not here).
FROM eclipse-temurin:21-jdk AS build
WORKDIR /app
COPY .mvn/ .mvn/
COPY mvnw pom.xml ./
RUN --mount=type=cache,target=/root/.m2 ./mvnw -B -q dependency:go-offline
COPY src/ src/
RUN --mount=type=cache,target=/root/.m2 ./mvnw -B -q package -DskipTests \
    && cp target/eventflow-inventario-*.jar app.jar

# Runtime: only the JRE and the jar, as an unprivileged user.
# curl is there only for the HEALTHCHECK (the JRE image has neither curl nor wget).
FROM eclipse-temurin:21-jre
RUN apt-get update \
    && apt-get install -y --no-install-recommends curl \
    && rm -rf /var/lib/apt/lists/* \
    && useradd --system --uid 10001 eventflow
# Event images: the named volume of the Compose file inherits this owner on first use.
RUN mkdir -p /data/imagens && chown eventflow /data/imagens
WORKDIR /app
COPY --from=build /app/app.jar app.jar
USER eventflow
EXPOSE 8082
HEALTHCHECK --interval=10s --timeout=3s --start-period=60s --retries=5 \
  CMD curl -fsS "http://localhost:${PORT:-8082}/actuator/health" || exit 1
ENTRYPOINT ["java", "-jar", "/app/app.jar"]
