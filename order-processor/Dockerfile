# syntax=docker/dockerfile:1

# ---- build ----
FROM eclipse-temurin:21-jdk-alpine AS build
WORKDIR /src
# Wrapper and pom first: the dependency layer is cached while pom.xml does not change.
COPY .mvn .mvn
COPY mvnw pom.xml ./
RUN ./mvnw -B -q dependency:go-offline
COPY src ./src
# Tests run in CI and locally (`./mvnw verify`); the image build only packages.
RUN ./mvnw -B -q package -DskipTests \
 && java -Djarmode=tools -jar target/order-processor-*.jar extract --layers --launcher --destination /out

# ---- runtime ----
FROM eclipse-temurin:21-jre-alpine
RUN addgroup -S spring && adduser -S spring -G spring
WORKDIR /app
# Layered copy: dependencies change less often than application classes.
COPY --from=build --chown=spring:spring /out/dependencies/ ./
COPY --from=build --chown=spring:spring /out/spring-boot-loader/ ./
COPY --from=build --chown=spring:spring /out/snapshot-dependencies/ ./
COPY --from=build --chown=spring:spring /out/application/ ./
USER spring:spring
EXPOSE 8080
# Heap sized from the container memory limit; exec form so the JVM is PID 1 and receives SIGTERM.
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=75", "-XX:+ExitOnOutOfMemoryError", "org.springframework.boot.loader.launch.JarLauncher"]
