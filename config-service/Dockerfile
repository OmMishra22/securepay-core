# Stage 1: Build (official Maven image pinned to JDK 17; the dependency cache survives retries and is shared by all services)
FROM maven:3.9-eclipse-temurin-17 AS builder
WORKDIR /build
COPY pom.xml .
COPY src ./src
RUN --mount=type=cache,id=securepay-m2,target=/root/.m2,sharing=locked \
    ok=0; for attempt in 1 2 3 4; do \
      mvn -B -q clean package -Dmaven.test.skip=true -Dmaven.wagon.http.retryHandler.count=5 && ok=1 && break; \
      echo "Build attempt $attempt failed (usually a network hiccup); retrying"; sleep 5; \
    done; [ "$ok" = 1 ]

# Stage 2: Runtime
FROM eclipse-temurin:17-jre-alpine
WORKDIR /app
COPY --from=builder /build/target/*.jar app.jar
ENTRYPOINT ["java", "-jar", "/app/app.jar"]
