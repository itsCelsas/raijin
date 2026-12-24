plugins {
    kotlin("jvm")
}

version = "2.0.0"

dependencies {
    compileOnly(project(":sdk"))
    compileOnly(project(":examples:community-dungeon-core"))
}
