plugins {
    kotlin("jvm")
}

version = "1.2.0"

dependencies {
    compileOnly(project(":sdk"))
    compileOnly(project(":examples:community-dungeon-core"))
}
