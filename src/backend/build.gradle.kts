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
        // Spec 053 L-001 — LangChain4j branch (see ai-chat/build.gradle.kts).
        mavenBom("dev.langchain4j:langchain4j-bom:1.22.0")
    }
}

configurations {
    compileOnly {
        extendsFrom(configurations.annotationProcessor.get())
    }
}

dependencies {
    // Internal modules
    implementation(project(":common"))
    implementation(project(":billing"))
    implementation(project(":ai-chat"))
    implementation(project(":exports"))
    implementation(project(":linkedin"))

    // Spring Boot Starters (provided by sboot at runtime)
    implementation("org.springframework.boot:spring-boot-starter-web")
    implementation("org.springframework.boot:spring-boot-starter-data-jpa")
    implementation("org.springframework.boot:spring-boot-starter-security")
    implementation("org.springframework.boot:spring-boot-starter-validation")
    implementation("org.springframework.boot:spring-boot-starter-mail")
    // Wave 31 — Caffeine cache for SalarySuggestionService.
    implementation("com.github.ben-manes.caffeine:caffeine:3.1.8")
    // Wave 28 / spec 020 Phase 2 — Bucket4j 8.x in-memory token-bucket
    // rate limiter on the public-API surface (anti-bot defense).
    // Redis-backed proxy-manager swap is documented as the cutover trigger
    // when 2nd app replica deploys OR a single tenant sustains >50 RPS.
    implementation("com.bucket4j:bucket4j-core:8.10.1")
    implementation("org.springframework.security:spring-security-oauth2-jose")
    implementation("org.springframework.security:spring-security-oauth2-resource-server")
    // Spec 041 — Swagger annotations for the partner API (@Operation/@Tag).
    // Runtime provided by sboot's springdoc starter; compile-time only here.
    compileOnly("io.swagger.core.v3:swagger-annotations:2.2.28")
    // Wave 26 (spec 018): Google OAuth2 sign-in — InterviewMe as RP/Client to Google's IdP.
    // Distinct from oauth2-resource-server (Wave 21, where we are the IdP).
    implementation("org.springframework.boot:spring-boot-starter-oauth2-client")

    // JWT
    implementation("io.jsonwebtoken:jjwt-api:0.12.5")
    runtimeOnly("io.jsonwebtoken:jjwt-impl:0.12.5")
    runtimeOnly("io.jsonwebtoken:jjwt-jackson:0.12.5")

    // Hypersistence Utils for JSONB support
    implementation("io.hypersistence:hypersistence-utils-hibernate-63:3.7.0")

    // Spec 053 L-001 — ai-chat applies plain `java` (no java-library api()), so the
    // LangChain4j core types backend code uses (ChatModel, AiServices, guardrails) are
    // declared here. Provider modules stay in ai-chat (BYOK factory lives there).
    implementation("dev.langchain4j:langchain4j")
    implementation("dev.langchain4j:langchain4j-core")

    // LadybugDB Embedded Graph Database
    implementation("com.ladybugdb:lbug:${property("ladybugDbVersion")}")

    // Lombok
    compileOnly("org.projectlombok:lombok")
    annotationProcessor("org.projectlombok:lombok")

    // Test dependencies
    testImplementation("org.springframework.boot:spring-boot-starter-test")
    // v1.88.2 — align launcher with jupiter engine so filtered local test runs discover tests
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
    testImplementation("org.springframework.security:spring-security-test")

    // Spec 049 — LlmUsageTrackingServiceTest asserts the gen_ai.* meters against a
    // SimpleMeterRegistry. :ai-chat declares micrometer as `implementation`, so it is
    // not on this module's compile classpath transitively.
    testImplementation("io.micrometer:micrometer-core")
    testRuntimeOnly("com.h2database:h2")

    // Testcontainers for integration tests
    testImplementation("org.testcontainers:testcontainers:1.21.0")
    testImplementation("org.testcontainers:postgresql:1.21.0")
    testImplementation("org.testcontainers:junit-jupiter:1.21.0")
    // LadybugDB is embedded — no testcontainer needed
    testRuntimeOnly("org.postgresql:postgresql")
}

tasks.withType<Test> {
    // JUnit Platform + the docker tag filter are configured in the root build (Spec 053 C-001)
    // Docker API version required by Docker Engine 29+ (minimum API 1.44)
    systemProperty("DOCKER_API_VERSION", "1.44")
    environment("DOCKER_API_VERSION", "1.44")
}
