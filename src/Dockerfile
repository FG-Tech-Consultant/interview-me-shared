FROM eclipse-temurin:21.0.13_9-jre@sha256:ca73b4d3961703d6d7830a4361f49ef0478f8f28b39defc07bb72f4cc7f834f6

WORKDIR /app

# Create non-root user
RUN groupadd -r spring && useradd -r -g spring spring

# Copy pre-built JAR (built by: ./buildImage.sh)
COPY sboot/build/libs/sboot-*.jar app.jar

# Create data dir and change ownership
RUN mkdir -p /app/data /app/logs && chown -R spring:spring /app

USER spring:spring

EXPOSE 8080

# CVE-2026-114938 (HotSpot Base64 decode intrinsic, AVX-512 VBMI path): official
# workaround while the base image is below Temurin 21.0.13.1. Remove both -XX flags
# together with the base-image bump that brings the fixed JDK.
ENTRYPOINT ["java", \
    "-XX:+UnlockDiagnosticVMOptions", \
    "-XX:-UseBASE64Intrinsics", \
    "-XX:+UseContainerSupport", \
    "-XX:MaxRAMPercentage=75.0", \
    "-Djava.security.egd=file:/dev/./urandom", \
    "-jar", \
    "app.jar"]
