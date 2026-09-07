FROM eclipse-temurin:21-jre

WORKDIR /app

# Create non-root user
RUN groupadd -r spring && useradd -r -g spring spring

# Copy pre-built JAR (built by: ./buildImage.sh)
COPY sboot/build/libs/sboot-*.jar app.jar

# Create data dir and change ownership
RUN mkdir -p /app/data /app/logs && chown -R spring:spring /app

USER spring:spring

EXPOSE 8080

ENTRYPOINT ["java", \
    "-XX:+UseContainerSupport", \
    "-XX:MaxRAMPercentage=75.0", \
    "-Djava.security.egd=file:/dev/./urandom", \
    "-jar", \
    "app.jar"]
