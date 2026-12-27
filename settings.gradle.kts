pluginManagement {
    repositories {
        maven("https://maven.fabricmc.net/") {
            name = "Fabric"
        }
        mavenCentral()
        gradlePluginPortal()
    }
}

rootProject.name = "raijin"

include(
    ":sdk",
    ":registry",
    ":runtime",
    ":fabric-host",
    ":examples:community-dungeon-core",
    ":examples:acme-dungeons",
    ":examples:odin-map-port",
)
