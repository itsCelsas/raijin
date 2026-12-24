pluginManagement {
    repositories {
        maven("https://maven.fabricmc.net/") {
            name = "Fabric"
        }
        mavenCentral()
        gradlePluginPortal()
    }
}

rootProject.name = "skyblock-platform"

include(
    ":sdk",
    ":registry",
    ":runtime",
    ":fabric-host",
    ":examples:community-dungeon-core",
    ":examples:acme-dungeons",
    ":examples:odin-map-port",
)
