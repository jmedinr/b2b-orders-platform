ARG JDK_IMAGE=eclipse-temurin:21.0.13_9-jdk-alpine
ARG JRE_IMAGE=eclipse-temurin:21.0.13_9-jre-alpine

# ---- build ----
FROM ${JDK_IMAGE} AS build
WORKDIR /src
# Wrapper and pom first: the dependency layer is cached while pom.xml does not change.
COPY .mvn .mvn
COPY mvnw pom.xml ./
# -C (--strict-checksums): a dependency whose checksum does not match fails the build instead of warning.
# `sh ./mvnw` does not depend on the executable bit surviving checkout on every OS.
RUN sh ./mvnw -B -q -C dependency:go-offline
COPY src ./src
# Tests run in CI and locally (`./mvnw verify`); the image build only packages.
RUN sh ./mvnw -B -q -C package -DskipTests \
 && java -Djarmode=tools -jar target/order-processor-*.jar extract --layers --launcher --destination /out

# ---- runtime ----
FROM ${JRE_IMAGE}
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
