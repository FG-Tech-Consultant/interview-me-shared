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
        // Spec 053 L-001 — versions for the langchain4j-* modules :ai-chat brings in transitively.
        mavenBom("dev.langchain4j:langchain4j-bom:1.22.0")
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
    implementation(project(":ai-chat"))

    implementation("org.springframework.boot:spring-boot-starter-web")
    implementation("org.springframework.boot:spring-boot-starter-data-jpa")
    implementation("org.springframework.boot:spring-boot-starter-security")
    implementation("org.springframework.boot:spring-boot-starter-validation")

    // Hypersistence Utils for JSONB support
    implementation("io.hypersistence:hypersistence-utils-hibernate-63:3.7.0")

    // PDF parsing (LinkedIn analyzer)
    implementation("org.apache.pdfbox:pdfbox:3.0.1")

    // CSV parsing (LinkedIn ZIP data import)
    implementation("org.apache.commons:commons-csv:1.12.0")

    compileOnly("org.projectlombok:lombok")
    annotationProcessor("org.projectlombok:lombok")

    testImplementation("org.springframework.boot:spring-boot-starter-test")
    // v1.88.2 — align launcher with jupiter engine so filtered local test runs discover tests
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

