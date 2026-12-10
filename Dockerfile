# syntax=docker/dockerfile:1

# ---- Build stage: compile and package the WAR with the pinned Maven wrapper ----
FROM eclipse-temurin:21-jdk-noble AS build
WORKDIR /workspace

COPY .mvn/ .mvn/
COPY mvnw pom.xml ./
RUN chmod +x mvnw && ./mvnw -B -q dependency:go-offline

COPY src/ src/
# Tests run in CI (`./mvnw verify` with Testcontainers); the image build only packages.
RUN ./mvnw -B -q package -DskipTests

# ---- Runtime stage: JRE only, non-root user ----
FROM eclipse-temurin:21-jre-noble
RUN apt-get update \
    && apt-get install -y --no-install-recommends curl \
    && rm -rf /var/lib/apt/lists/* \
    && groupadd --system assetops \
    && useradd --system --gid assetops --no-create-home assetops

WORKDIR /app
COPY --from=build /workspace/target/assetops.war /app/assetops.war

USER assetops
EXPOSE 8080
ENV JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=75 -Duser.timezone=UTC"

# The WAR is executable (embedded Tomcat 10.1); the same file deploys to an external Tomcat.
ENTRYPOINT ["java", "-jar", "/app/assetops.war"]
