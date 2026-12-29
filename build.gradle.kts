import org.gradle.api.tasks.testing.Test
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.tasks.KotlinCompile

plugins {
    kotlin("jvm") version "2.5.0" apply false
    id("net.fabricmc.fabric-loom") version "1.19.6" apply false
}

val platformVersion = providers.gradleProperty("platform_version").get()

allprojects {
    group = "dev.raijin"
    version = platformVersion

    repositories {
        mavenCentral()
        maven("https://maven.fabricmc.net/")
    }
}

subprojects {
    tasks.withType<JavaCompile>().configureEach {
        options.encoding = "UTF-8"
        options.release.set(25)
    }

    tasks.withType<KotlinCompile>().configureEach {
        compilerOptions {
            jvmTarget.set(JvmTarget.JVM_25)
            freeCompilerArgs.addAll("-Xjsr305=strict")
        }
    }

    tasks.withType<Test>().configureEach {
        useJUnitPlatform()
        System.getProperty("renderUiPreviews")?.let { systemProperty("renderUiPreviews", it) }
        testLogging {
            events("passed", "skipped", "failed")
        }
    }
}
