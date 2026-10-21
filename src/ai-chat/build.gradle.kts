plugins {
    java
    id("org.springframework.boot") apply false
    id("io.spring.dependency-management")
}

group = "com.interviewme"
version = "1.0.0"

java {
    sourceCompatibility = JavaVersion.VERSION_21
}

dependencyManagement {
    imports {
        mavenBom(org.springframework.boot.gradle.plugin.SpringBootPlugin.BOM_COORDINATES)
    }
}

configurations {
    compileOnly {
        extendsFrom(configurations.annotationProcessor.get())
    }
}

dependencies {
    implementation(project(":common"))
    implementation(project(":billing"))

    implementation("org.springframework.boot:spring-boot-starter-web")
    implementation("org.springframework.boot:spring-boot-starter-data-jpa")
    implementation("org.springframework.boot:spring-boot-starter-security")
    implementation("org.springframework.boot:spring-boot-starter-validation")

    // Spec 049 — live LLM telemetry meters. Micrometer is Spring Boot's native
    // metrics facade (already pulled in by actuator in :sboot); declaring the core
    // artifact here lets :ai-chat compile against MeterRegistry without dragging
    // the whole actuator into a plain library module. Version from the Boot BOM.
    implementation("io.micrometer:micrometer-core")

    // impl/langfuse — LLM traces exported over OTLP/HTTP to Langfuse (/api/public/otel).
    // Plain OTel SDK, versions from the Boot BOM (opentelemetry 1.49.0). No agent, no
    // global registration (see LangfuseConfiguration). The JDK HttpClient sender replaces
    // the default OkHttp one, so no okhttp/kotlin-stdlib lands on the classpath.
    implementation("io.opentelemetry:opentelemetry-sdk")
    implementation("io.opentelemetry:opentelemetry-exporter-otlp") {
        exclude(group = "io.opentelemetry", module = "opentelemetry-exporter-sender-okhttp")
    }
    implementation("io.opentelemetry:opentelemetry-exporter-sender-jdk")

    // Hypersistence Utils for JSONB/pgvector support
    implementation("io.hypersistence:hypersistence-utils-hibernate-63:3.7.0")

    // LangChain4j for query routing and embeddings
    implementation("dev.langchain4j:langchain4j:1.11.0")
    implementation("dev.langchain4j:langchain4j-ollama:1.11.0")

    // LadybugDB Embedded Graph Database
    implementation("com.ladybugdb:lbug:${property("ladybugDbVersion")}")

    compileOnly("org.projectlombok:lombok")
    annotationProcessor("org.projectlombok:lombok")

    // Spec 037 — unit tests for FakeLlmClient + FakeLlmHolder + FakeLlmBehavior
    testImplementation("org.springframework.boot:spring-boot-starter-test")
    // impl/langfuse — InMemorySpanExporter for asserting the exported span tree.
    testImplementation("io.opentelemetry:opentelemetry-sdk-testing")
    // Spec 048 — align the launcher with the jupiter engine (5.12/1.12); without
    // this Gradle's bundled launcher mismatches and discovery fails with
    // "OutputDirectoryProvider not available".
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

