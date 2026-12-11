// Applied to every version in settings.gradle.kts; properties come from gradle.properties
// and versions/<version>/gradle.properties.
import net.fabricmc.loom.api.LoomGradleExtensionAPI

plugins {
    // Both variants are on the classpath; one is applied below, by Minecraft version.
    id("net.fabricmc.fabric-loom-remap") apply false
    id("net.fabricmc.fabric-loom") apply false
}

val minecraft = stonecutter.current.version
fun prop(key: String) = property(key).toString()
/** Mod ids of the replay mods this version can drive: "replaymod", "flashback", or both. */
val replayIds = prop("deps.replay").split(",").map { it.trim() }.filter { it.isNotEmpty() }
val replayVersions = prop("deps.replay_version").split(",").map { it.trim() }.filter { it.isNotEmpty() }
require(replayIds.size == replayVersions.size && replayIds.isNotEmpty()) {
    "deps.replay and deps.replay_version must have the same number of entries"
}
val backends = listOf("replaymod", "flashback")
/** 26.1 and later ship without obfuscation: no mappings, no remapping, plain configurations. */
val unobfuscated = stonecutter.eval(minecraft, ">=26.1")
val javaVersion = when {
    stonecutter.eval(minecraft, ">=26.1") -> 25
    stonecutter.eval(minecraft, ">=1.20.5") -> 21
    else -> 17
}

apply(plugin = if (unobfuscated) "net.fabricmc.fabric-loom" else "net.fabricmc.fabric-loom-remap")
val loom = extensions.getByType<LoomGradleExtensionAPI>()

version = "${prop("mod.version")}+$minecraft"
group = "dev.mcreplay"
base.archivesName = "mc-replay-client-bridge"

repositories {
    exclusiveContent {
        forRepository { maven("https://api.modrinth.com/maven") { name = "Modrinth" } }
        filter { includeGroup("maven.modrinth") }
    }
}

dependencies {
    "minecraft"("com.mojang:minecraft:$minecraft")
    if (!unobfuscated) "mappings"(loom.officialMojangMappings())
    (if (unobfuscated) "implementation" else "modImplementation")("net.fabricmc:fabric-loader:${prop("deps.fabric_loader")}")
    // The replay mod is installed next to the bridge; compile against it only.
    val compileOnlyConfig = if (unobfuscated) "compileOnly" else "modCompileOnly"
    for ((modId, verId) in replayIds.zip(replayVersions)) {
        compileOnlyConfig("maven.modrinth:$modId:$verId")
    }
}

sourceSets.main {
    java {
        // Each replay mod's adapter lives in its own package and only builds where that mod exists.
        for (other in backends - replayIds.toSet()) exclude("dev/mcreplay/bridge/$other/**")
    }
}

java {
    sourceCompatibility = JavaVersion.toVersion(javaVersion)
    targetCompatibility = JavaVersion.toVersion(javaVersion)
    // Gradle itself may run on an older JDK; compile with the one this Minecraft needs.
    toolchain.languageVersion = JavaLanguageVersion.of(javaVersion)
}

tasks {
    val checkDepth = register<JavaExec>("checkDepth") {
        dependsOn(testClasses)
        classpath = sourceSets.test.get().runtimeClasspath
        mainClass = "dev.mcreplay.bridge.DepthCaptureTest"
        javaLauncher = project.extensions.getByType<JavaToolchainService>().launcherFor(
            project.extensions.getByType<JavaPluginExtension>().toolchain)
    }
    named("check") { dependsOn(checkDepth) }
    // Tests use a standalone main so all three Java versions need no test framework dependency.
    withType<Test>().configureEach { failOnNoDiscoveredTests = false }
    withType<JavaCompile>().configureEach { options.release = javaVersion }

    processResources {
        // Single-backend jars keep an explicit mod dependency; dual-backend jars detect the
        // installed mod lazily at runtime via FabricLoader.isModLoaded.
        val props = mapOf(
            "version" to project.version.toString(),
            "minecraft" to prop("mod.mc_compat"),
            "replay" to (replayIds.singleOrNull() ?: "__REMOVE__"),
            // Mixin's own compatibility levels stop at 21; newer class files still load.
            "java" to minOf(javaVersion, 21).toString(),
        )
        inputs.properties(props)
        filesMatching(listOf("fabric.mod.json", "*.mixins.json")) {
            expand(props)
            if (replayIds.size > 1) {
                filter { line -> line.replace(", \"__REMOVE__\": \"*\"", "") }
            }
        }
    }

    register<Copy>("collectJar") {
        group = "build"
        description = "Copies this version's finished jar to build/libs/ at the root."
        from(named<AbstractArchiveTask>(if (unobfuscated) "jar" else "remapJar").flatMap { it.archiveFile })
        into(rootProject.layout.buildDirectory.dir("libs"))
    }
}
