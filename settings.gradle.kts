pluginManagement {
    repositories {
        maven("https://maven.fabricmc.net/") { name = "Fabric" }
        maven("https://maven.kikugie.dev/releases") { name = "KikuGie Releases" }
        mavenCentral()
        gradlePluginPortal()
    }
    plugins {
        // Minecraft up to 1.21.11 is obfuscated and needs remapping; 26.1 and later ship
        // with readable names and use the plain plugin. build.gradle.kts picks one per version.
        id("net.fabricmc.fabric-loom-remap") version "1.19.7"
        id("net.fabricmc.fabric-loom") version "1.19.7"
    }
}

plugins {
    // One source tree, one jar per Minecraft version: https://stonecutter.kikugie.dev
    id("dev.kikugie.stonecutter") version "0.9.8"
}

stonecutter {
    create(rootProject) {
        // Each version picks its replay mod in versions/<version>/gradle.properties.
        versions(
            "1.20.1",
            "1.21.1", "1.21.4", "1.21.5", "1.21.6", "1.21.8", "1.21.10", "1.21.11",
            "26.1.2", "26.2", "26.3", "26.4",
        )
        vcsVersion = "1.20.1"
    }
}

rootProject.name = "mc-replay-client-bridge"
