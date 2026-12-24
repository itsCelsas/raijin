plugins {
    kotlin("jvm")
}

val asmVersion = providers.gradleProperty("asm_version").get()
val gsonVersion = providers.gradleProperty("gson_version").get()
val junitVersion = providers.gradleProperty("junit_version").get()
val junitPlatformVersion = providers.gradleProperty("junit_platform_version").get()

dependencies {
    api(project(":sdk"))
    api(project(":registry"))
    implementation("org.ow2.asm:asm:$asmVersion")
    implementation("org.ow2.asm:asm-tree:$asmVersion")
    implementation("com.google.code.gson:gson:$gsonVersion")

    testImplementation("org.junit.jupiter:junit-jupiter-api:$junitVersion")
    testRuntimeOnly("org.junit.jupiter:junit-jupiter-engine:$junitVersion")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher:$junitPlatformVersion")
}

val exampleCoreCfg = configurations.create("exampleCoreJar") { isTransitive = false }
val exampleAcmeCfg = configurations.create("exampleAcmeJar") { isTransitive = false }
val exampleOdinCfg = configurations.create("exampleOdinJar") { isTransitive = false }

dependencies {
    add(exampleCoreCfg.name, project(":examples:community-dungeon-core"))
    add(exampleAcmeCfg.name, project(":examples:acme-dungeons"))
    add(exampleOdinCfg.name, project(":examples:odin-map-port"))
}

tasks.test {
    inputs.files(exampleCoreCfg, exampleAcmeCfg, exampleOdinCfg)
    doFirst {
        systemProperty("example.core.jar", exampleCoreCfg.singleFile.absolutePath)
        systemProperty("example.acme.jar", exampleAcmeCfg.singleFile.absolutePath)
        systemProperty("example.odin.jar", exampleOdinCfg.singleFile.absolutePath)
    }
}

tasks.register<JavaExec>("verifyLivePlatform") {
    group = "verification"
    description = "Runs the live sandboxed runtime against the real built example module JARs."
    classpath = sourceSets.main.get().runtimeClasspath
    mainClass.set("dev.skyblock.platform.runtime.PlatformLiveDemoMain")
    inputs.files(exampleCoreCfg, exampleAcmeCfg, exampleOdinCfg)
    doFirst {
        args(
            exampleCoreCfg.singleFile.absolutePath,
            exampleAcmeCfg.singleFile.absolutePath,
            exampleOdinCfg.singleFile.absolutePath,
        )
    }
}
