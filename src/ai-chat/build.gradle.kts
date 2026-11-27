plugins {
    // java-library (not plain java) so the fhg-kit types below can be declared
    // `api`: they appear in this module's public signatures (LlmPricingService,
    // LlmUsageTrackingService, the aichat.kit adapters) and :backend compiles
    // against them.
    `java-library`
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

    // fhg-kit alignment, wave 1 (2026-10-25): the framework-free LLM usage
    // ledger types (AiUsageEvent / AiUsageRecorder / PriceTable / CostEstimator).
    // Version pinned by fhgKitVersion in gradle.properties; resolution rules in
    // the root build.gradle.kts. The kit's Spring Boot starter is NOT used.
    api(platform("io.github.fhgomes:fhg-kit-bom:${property("fhgKitVersion")}"))
    api("io.github.fhgomes:fhg-kit-llm")

    implementation("org.springframework.boot:spring-boot-starter-web")
    implementation("org.springframework.boot:spring-boot-starter-data-jpa")
    implementation("org.springframework.boot:spring-boot-starter-security")
    implementation("org.springframework.boot:spring-boot-starter-validation")

    // Spec 049 — live LLM telemetry meters. Micrometer is Spring Boot's native
    // metrics facade (already pulled in by actuator in :sboot); declaring the core
    // artifact here lets :ai-chat compile against MeterRegistry without dragging
    // the whole actuator into a plain library module. Version from the Boot BOM.
    implementation("io.micrometer:micrometer-core")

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
    // Spec 048 — align the launcher with the jupiter engine (5.12/1.12); without
    // this Gradle's bundled launcher mismatches and discovery fails with
    // "OutputDirectoryProvider not available".
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

tasks.withType<Test> {
    useJUnitPlatform()
}
