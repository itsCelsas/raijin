plugins {
    kotlin("jvm")
    id("net.fabricmc.fabric-loom")
}

val minecraftVersion = providers.gradleProperty("minecraft_version").get()
val fabricLoaderVersion = providers.gradleProperty("fabric_loader_version").get()
val fabricApiVersion = providers.gradleProperty("fabric_api_version").get()
val fabricKotlinVersion = providers.gradleProperty("fabric_kotlin_version").get()
val hypixelModApiVersion = providers.gradleProperty("hypixel_mod_api_version").get()
val asmVersion = providers.gradleProperty("asm_version").get()
val junitVersion = providers.gradleProperty("junit_version").get()
val junitPlatformVersion = providers.gradleProperty("junit_platform_version").get()

base {
    archivesName.set("skyblock-platform-fabric-$minecraftVersion")
}

dependencies {
    minecraft("com.mojang:minecraft:$minecraftVersion")
    implementation("net.fabricmc:fabric-loader:$fabricLoaderVersion")
    implementation("net.fabricmc.fabric-api:fabric-api:$fabricApiVersion")
    implementation("net.fabricmc:fabric-language-kotlin:$fabricKotlinVersion")
    implementation("net.hypixel:mod-api:$hypixelModApiVersion")

    implementation(project(":sdk"))
    implementation(project(":registry"))
    implementation(project(":runtime"))
    include(project(":sdk"))
    include(project(":registry"))
    include(project(":runtime"))
    include("org.ow2.asm:asm:$asmVersion")
    include("org.ow2.asm:asm-tree:$asmVersion")

    testImplementation("org.junit.jupiter:junit-jupiter-api:$junitVersion")
    testRuntimeOnly("org.junit.jupiter:junit-jupiter-engine:$junitVersion")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher:$junitPlatformVersion")
}

tasks.processResources {
    inputs.property("version", project.version)
    inputs.property("minecraft_version", minecraftVersion)
    filesMatching("fabric.mod.json") {
        expand(
            "version" to project.version,
            "minecraft_version" to minecraftVersion,
        )
    }
}
