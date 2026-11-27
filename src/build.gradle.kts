plugins {
    java
    id("org.springframework.boot") version "3.5.16" apply false
    id("io.spring.dependency-management") version "1.1.7" apply false
}

allprojects {
    repositories {
        // Every third-party artifact comes from Central. The fhg-kit group is
        // excluded on purpose: a lookup for it must never fall through to a
        // public repository where a same-named artifact could be squatted.
        mavenCentral {
            content { excludeGroup("io.github.fhgomes") }
        }
        // fhg-kit (wave fhg-kit-llm, 2026-10-25): first ~/.m2 — where
        // `publishToMavenLocal` in the kit checkout puts a version under test —
        // then GitHub Packages. Both are content-filtered to the kit's group so
        // mavenLocal (which Gradle otherwise treats as a slow, unverifiable
        // source) is consulted for nothing else. See gradle.properties
        // (fhgKitVersion) for the bump procedure.
        mavenLocal {
            content { includeGroup("io.github.fhgomes") }
        }
        maven {
            name = "GitHubPackages"
            url = uri("https://maven.pkg.github.com/fhgomes/fhg-kit")
            credentials {
                // GitHub Packages needs a token even for public packages
                // (read:packages). Environment first, then ~/.gradle/gradle.properties;
                // nothing is ever committed. Unset = anonymous, which only matters
                // when the version is absent from ~/.m2 (401 then names the cause).
                username = System.getenv("GITHUB_ACTOR")
                    ?: (findProperty("gpr.user") as String?) ?: ""
                password = System.getenv("GITHUB_TOKEN")
                    ?: (findProperty("gpr.key") as String?) ?: ""
            }
            content { includeGroup("io.github.fhgomes") }
        }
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
