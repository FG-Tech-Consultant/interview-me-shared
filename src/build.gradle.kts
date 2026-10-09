plugins {
    java
    id("org.springframework.boot") version "3.5.16" apply false
    id("io.spring.dependency-management") version "1.1.7" apply false
}

allprojects {
    repositories {
        mavenCentral()
    }
}

subprojects {
    apply(plugin = "java")

    java {
        toolchain {
            languageVersion.set(JavaLanguageVersion.of(21))
        }
    }

    tasks.withType<JavaCompile> {
        options.encoding = "UTF-8"
        options.compilerArgs.add("-parameters")
    }

    // Spec 053 C-001: one JUnit Platform config for every module. Modules must NOT call
    // useJUnitPlatform() again (it would reset the tag filter). `-PexcludeDocker` skips
    // the Testcontainers classes tagged @Tag("docker").
    tasks.withType<Test>().configureEach {
        useJUnitPlatform {
            if (project.hasProperty("excludeDocker")) {
                excludeTags("docker")
            }
        }
    }
}
