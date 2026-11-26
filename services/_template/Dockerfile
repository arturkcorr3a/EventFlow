# Build: compiles and packages the jar (tests run in the pipeline, not here).
FROM eclipse-temurin:21-jdk AS build
WORKDIR /app
COPY .mvn/ .mvn/
COPY mvnw pom.xml ./
RUN --mount=type=cache,target=/root/.m2 ./mvnw -B -q dependency:go-offline
COPY src/ src/
RUN --mount=type=cache,target=/root/.m2 ./mvnw -B -q package -DskipTests \
    && cp target/eventflow-__service__-*.jar app.jar

# Runtime: only the JRE and the jar, as an unprivileged user.
FROM eclipse-temurin:21-jre
RUN useradd --system --uid 10001 eventflow
WORKDIR /app
COPY --from=build /app/app.jar app.jar
USER eventflow
EXPOSE __port__
ENTRYPOINT ["java", "-jar", "/app/app.jar"]
