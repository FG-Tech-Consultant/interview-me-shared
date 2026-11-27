plugins {
    java
    id("org.springframework.boot")
    id("io.spring.dependency-management")
}

group = "com.interviewme"
version = project.property("appVersion") as String

java {
    sourceCompatibility = JavaVersion.VERSION_21
}

// Spec 053 L-001 — the Boot plugin imports the Boot BOM here implicitly; the langchain4j-* modules
// that :ai-chat / :backend bring in transitively need their own BOM for a version.
dependencyManagement {
    imports {
        mavenBom("dev.langchain4j:langchain4j-bom:1.22.0")
    }
}

configurations {
    compileOnly {
        extendsFrom(configurations.annotationProcessor.get())
    }
}

dependencies {
    // All application modules
    implementation(project(":common"))
    implementation(project(":billing"))
    implementation(project(":ai-chat"))
    implementation(project(":exports"))
    implementation(project(":linkedin"))
    implementation(project(":backend"))

    // Spring Boot Starters
    implementation("org.springframework.boot:spring-boot-starter-web")
    implementation("org.springframework.boot:spring-boot-starter-data-jpa")
    implementation("org.springframework.boot:spring-boot-starter-security")
    implementation("org.springframework.boot:spring-boot-starter-actuator")
    implementation("org.springframework.boot:spring-boot-starter-validation")
    implementation("org.springframework.boot:spring-boot-starter-aop")
    implementation("org.springframework.boot:spring-boot-starter-mail")
    implementation("org.springframework.security:spring-security-oauth2-jose")
    implementation("org.springframework.security:spring-security-oauth2-resource-server")
    // Wave 26 (spec 018): Google OAuth2 sign-in (RP / OIDC client).
    implementation("org.springframework.boot:spring-boot-starter-oauth2-client")
    implementation("org.springdoc:springdoc-openapi-starter-webmvc-ui:2.8.4")

    // Database
    runtimeOnly("org.postgresql:postgresql")
    implementation("org.liquibase:liquibase-core:4.25.1")

    // JWT
    implementation("io.jsonwebtoken:jjwt-api:0.12.5")
    runtimeOnly("io.jsonwebtoken:jjwt-impl:0.12.5")
    runtimeOnly("io.jsonwebtoken:jjwt-jackson:0.12.5")

    // Hypersistence Utils for JSONB support
    implementation("io.hypersistence:hypersistence-utils-hibernate-63:3.7.0")

    // Lombok
    compileOnly("org.projectlombok:lombok")
    annotationProcessor("org.projectlombok:lombok")

    // Test dependencies
    testImplementation("org.springframework.boot:spring-boot-starter-test")
    testImplementation("org.springframework.security:spring-security-test")
    testRuntimeOnly("com.h2database:h2")
    // Spec 056 — Liquibase changeset + keyset source against a real Postgres (same versions as :backend).
    testImplementation("org.testcontainers:testcontainers:1.21.0")
    testImplementation("org.testcontainers:postgresql:1.21.0")
    testImplementation("org.testcontainers:junit-jupiter:1.21.0")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}


springBoot {
    mainClass.set("com.interviewme.Application")
    buildInfo()
}

// Copy frontend build to sboot static resources
val copyFrontend = tasks.register<Copy>("copyFrontend") {
    group = "build"
    description = "Copy frontend dist to sboot static resources"
    dependsOn(":frontend:npmBuild")
    from("${project.rootDir}/frontend/build")
    into("${project.layout.buildDirectory.get()}/resources/main/static")
}

tasks.named("processResources") {
    dependsOn(copyFrontend)
}
