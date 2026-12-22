import org.jetbrains.intellij.platform.gradle.TestFrameworkType

plugins {
    id("org.jetbrains.kotlin.jvm") version "2.4.21"
    id("org.jetbrains.intellij.platform") version "2.20.1"
}

group = "io.github.h0td0gd0g"
version = "0.1.1"

repositories {
    mavenCentral()
    intellijPlatform {
        defaultRepositories()
        localPlatformArtifacts()
    }
}

// Builds against an installed IDE with -PidePath=/opt/clion, and downloads one otherwise.
val idePath = providers.gradleProperty("idePath")
// More installed IDEs to check, separated by commas: -PcheckIdes=/opt/clion,/opt/pycharm
val checkIdes = providers.gradleProperty("checkIdes")

dependencies {
    implementation("com.google.code.gson:gson:2.13.2") { exclude(group = "com.google.errorprone") }
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.opentest4j:opentest4j:1.3.0")
    intellijPlatform {
        if (idePath.isPresent) local(idePath.get()) else intellijIdea("2026.2")
        testFramework(TestFrameworkType.Platform)
        pluginVerifier()
    }
}

kotlin {
    jvmToolchain(25)
    // Without copies of the platform's default methods, which may change.
    compilerOptions { freeCompilerArgs.add("-jvm-default=no-compatibility") }
}

intellijPlatform {
    buildSearchableOptions = false
    pluginConfiguration {
        ideaVersion {
            sinceBuild = "262"
            untilBuild = provider { null }
        }
    }
    pluginVerification {
        ides {
            if (checkIdes.isPresent) checkIdes.get().split(",").forEach { local(it) } else recommended()
        }
    }
}

tasks.test {
    // The tests that need a running Crescode are skipped without this. See test.sh.
    environment("CRESCODE_URL", providers.environmentVariable("CRESCODE_URL").getOrElse(""))
    testLogging { events("passed", "skipped", "failed"); exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL }
}
