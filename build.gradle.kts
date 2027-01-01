import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.springframework.boot.gradle.plugin.SpringBootPlugin

plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.spring)
    alias(libs.plugins.spring.boot)
    alias(libs.plugins.ktlint)
}

group = "io.github.amianriouta"
version = "0.1.0-SNAPSHOT"

java {
    toolchain {
        languageVersion = JavaLanguageVersion.of(25)
    }
}

kotlin {
    compilerOptions {
        jvmTarget = JvmTarget.JVM_25
        freeCompilerArgs.add("-Xjsr305=strict")
    }
}

repositories {
    mavenCentral()
}

// Generates the jOOQ classes from the schema produced by the Liquibase changelog (see JooqCodegen.kt).
val codegen: SourceSet = sourceSets.create("codegen")
val jooqOutputDir = layout.buildDirectory.dir("generated-sources/jooq")
val changelogDir = layout.projectDirectory.dir("src/main/resources/db/changelog")

dependencies {
    // The Spring Boot BOM manages jOOQ, Liquibase and Testcontainers for the app and the generator alike.
    implementation(platform(SpringBootPlugin.BOM_COORDINATES))
    implementation(platform(libs.spring.ai.bom))
    implementation(libs.spring.ai.starter.model.ollama)
    implementation(libs.spring.boot.starter.webmvc)
    implementation(libs.spring.boot.starter.security)
    implementation(libs.spring.boot.starter.thymeleaf)
    implementation(libs.thymeleaf.extras.springsecurity)
    implementation(libs.spring.boot.starter.actuator)
    implementation(libs.spring.boot.starter.validation)
    implementation(libs.spring.boot.starter.jooq)
    implementation(libs.spring.boot.starter.liquibase)
    implementation(libs.springdoc.openapi.webmvc)
    implementation(libs.jackson.module.kotlin)
    implementation(libs.jackson.dataformat.yaml)
    implementation(libs.pdfbox)
    implementation(libs.commons.csv)
    implementation(libs.jsoup)
    implementation(libs.htmx)
    implementation(libs.webjars.locator.lite)
    implementation(libs.java.diff.utils)
    implementation(libs.kotlin.reflect)
    runtimeOnly(libs.postgresql)

    testImplementation(libs.spring.boot.starter.test)
    testImplementation(libs.spring.boot.starter.webmvc.test)
    testImplementation(libs.spring.boot.starter.security.test)
    testImplementation(libs.spring.boot.testcontainers)
    testImplementation(libs.testcontainers.postgresql)
    testImplementation(libs.testcontainers.junit.jupiter)
    testRuntimeOnly(libs.junit.platform.launcher)

    "codegenImplementation"(platform(SpringBootPlugin.BOM_COORDINATES))
    "codegenImplementation"(libs.jooq.codegen)
    "codegenImplementation"(libs.liquibase.core)
    "codegenImplementation"(libs.testcontainers.postgresql)
    "codegenRuntimeOnly"(libs.postgresql)
    "codegenRuntimeOnly"(libs.slf4j.simple)
}

val generateJooq =
    tasks.register<JavaExec>("generateJooq") {
        group = "build"
        description = "Applies the Liquibase changelog to a temporary pgvector container and generates the jOOQ classes."
        classpath = codegen.runtimeClasspath
        mainClass = "io.github.amianriouta.rulefinder.codegen.JooqCodegenKt"
        systemProperties("org.jooq.no-logo" to "true", "org.jooq.no-tips" to "true")
        val image =
            libs.versions.pgvector.image
                .get()
        inputs.dir(changelogDir).withPathSensitivity(PathSensitivity.RELATIVE)
        inputs.property("image", image)
        outputs.dir(jooqOutputDir)
        outputs.cacheIf { true }
        argumentProviders.add(
            CommandLineArgumentProvider {
                listOf(
                    changelogDir.asFile.absolutePath,
                    jooqOutputDir.get().asFile.absolutePath,
                    "io.github.amianriouta.rulefinder.config.db.generated",
                    image,
                )
            },
        )
    }

sourceSets.main {
    kotlin.srcDir(generateJooq)
}

ktlint {
    version = libs.versions.ktlint.engine
    filter {
        exclude { it.file.path.contains("generated") }
    }
}

// Netty (through the WebClient of the Ollama starter) loads a native DNS resolver on macOS: allowed explicitly,
// or Java warns at startup, and will block it in a future release.
val nativeAccess = "--enable-native-access=ALL-UNNAMED"

tasks.bootRun {
    jvmArgs(nativeAccess)
}

tasks.bootJar {
    manifest {
        attributes("Enable-Native-Access" to "ALL-UNNAMED")
    }
}

tasks.test {
    useJUnitPlatform()
    jvmArgs(nativeAccess)
    systemProperties("org.jooq.no-logo" to "true", "org.jooq.no-tips" to "true")
    systemProperty(
        "rulefinder.test.image",
        libs.versions.pgvector.image
            .get(),
    )
    inputs.property(
        "image",
        libs.versions.pgvector.image
            .get(),
    )
}
