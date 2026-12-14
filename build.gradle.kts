plugins {
    id("org.springframework.boot") version "3.5.7" apply false
    id("io.spring.dependency-management") version "1.1.7" apply false
}

subprojects {
    group = "com.talentforge"
    version = "0.1.0-SNAPSHOT"

    apply(plugin = "java")

    extensions.configure<JavaPluginExtension> {
        toolchain {
            languageVersion.set(JavaLanguageVersion.of(21))
        }
    }

    repositories {
        mavenCentral()
    }

    tasks.withType<Test>().configureEach {
        useJUnitPlatform()
        // The PostgreSQL integration tests run only when these are set, so they
        // are inputs: changing them reruns the tests instead of reusing a result
        // in which the integration tests were skipped.
        listOf(
            "TALENTFORGE_IT_DB_URL",
            "TALENTFORGE_IT_DB_USER",
            "TALENTFORGE_IT_FLYWAY_LOCATIONS",
        ).forEach { name ->
            inputs.property(name, providers.environmentVariable(name).orElse(""))
        }
    }
}
