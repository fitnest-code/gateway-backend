FROM gradle:9.3-jdk25 AS builder
WORKDIR /app
ENV GRADLE_OPTS="-Dorg.gradle.internal.http.retry=8 -Dorg.gradle.internal.repository.max.retries=10"

# Dependencies get their own layer so source changes do not download them again.
COPY gradlew *.gradle gradle.propertie[s] ./
COPY gradle gradle
# annotationProcessor (lombok) is not part of `dependencies`, so resolve it here too; retry transient Maven Central 429s.
RUN for n in 1 2 3 4 5; do ./gradlew dependencies --no-daemon && ./gradlew dependencies --configuration annotationProcessor --no-daemon && exit 0; sleep 45; done; exit 1

COPY . .
# Retry transient Maven Central 429s.
RUN for n in 1 2 3 4 5; do ./gradlew bootJar --no-daemon && exit 0; sleep 45; done; exit 1
# Split the jar so a code change pushes only the small application layer.
RUN cp build/libs/*.jar app.jar && java -Djarmode=tools -jar app.jar extract --layers --destination extracted

FROM eclipse-temurin:25-jre
RUN groupadd -g 1001 fitnest && useradd -u 1001 -g fitnest -m fitnest
WORKDIR /app
COPY --from=builder /app/extracted/dependencies/ ./
COPY --from=builder /app/extracted/spring-boot-loader/ ./
COPY --from=builder /app/extracted/snapshot-dependencies/ ./
COPY --from=builder /app/extracted/application/ ./
# The chart sets no JVM options for gateway; without this it gets a 25% heap and SerialGC.
ENV JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=70.0 -XX:+UseG1GC"
USER 1001
EXPOSE 8080
ENTRYPOINT ["java", "-jar", "app.jar"]
