plugins { id("net.fabricmc.fabric-loom") }

val minecraftVersion = property("minecraft_version").toString()
version = "${property("mod_version")}+mc$minecraftVersion-fabric"
group = property("maven_group").toString()
base.archivesName = "afk-cinematics"

repositories {
    mavenCentral()
    exclusiveContent {
        forRepository { maven("https://api.modrinth.com/maven") }
        filter { includeGroup("maven.modrinth") }
    }
}

dependencies {
    minecraft("com.mojang:minecraft:$minecraftVersion")
    implementation("net.fabricmc:fabric-loader:${property("fabric_loader")}")
    implementation("net.fabricmc.fabric-api:fabric-api:${property("fabric_api")}")
    compileOnly("maven.modrinth:modmenu:${property("modmenu_version")}")
    implementation(project(":core"))
    if (minecraftVersion == "26.3" && providers.gradleProperty("ambientTest").isPresent) {
        runtimeOnly("maven.modrinth:ambientsounds:LFUkYKC1")
        runtimeOnly("maven.modrinth:creativecore:7YUEsxpw")
    }
}

java {
    toolchain.languageVersion = JavaLanguageVersion.of(25)
    withSourcesJar()
}

sourceSets.main { java.exclude("**/NeoForgeClient.java") }

if (minecraftVersion == "26.2" || minecraftVersion == "26.3") {
    fabricApi {
        configureTests {
            createSourceSet = true
            modId = "ohneb_afk_cinematics_tests"
            enableGameTests = false
            enableClientGameTests = true
            clearRunDirectory = false
            username = "CinematicTest"
        }
    }
    stonecutter.tasks.configureSource(sourceSets["gametest"])
    loom.runs.named("clientGameTest") {
        systemProperties.put("afkcinematics.test.artifacts", rootProject.file("artifacts/gametest-${project.name}").absolutePath)
        providers.gradleProperty("naturalSeconds").orNull?.let { systemProperties.put("afkcinematics.test.naturalSeconds", it) }
        providers.gradleProperty("cinematicCapture").orNull?.let { systemProperties.put("afkcinematics.test.capture", it) }
        providers.gradleProperty("cinematicScene").orNull?.let { systemProperties.put("afkcinematics.test.scene", it) }
        providers.gradleProperty("cinematicShots").orNull?.let { systemProperties.put("afkcinematics.test.shots", it) }
        systemProperties.put("fabric.client.gametest.disableNetworkSynchronizer", "true")
    }
}


if (providers.gradleProperty("smokeTest").isPresent) {
    apply(from = rootProject.file("gradle/smoke.gradle.kts"))
    stonecutter.tasks.configureSource(sourceSets["smoke"])
    loom.mods {
        register("ohneb_afk_cinematics") { sourceSet(sourceSets.main.get()) }
        register("ohneb_afk_cinematics_smoke") { sourceSet(sourceSets["smoke"]) }
    }
    loom.runs.named("client") {
        runDirectory.set(layout.buildDirectory.dir("run/smoke"))
        sourceSet.set("smoke")
        systemProperties.put("afkcinematics.smoke.result", rootProject.file("artifacts/smoke-${project.name}.txt").absolutePath)
        providers.gradleProperty("sceneWorld").orNull?.let { systemProperties.put("afkcinematics.smoke.world", it) }
    }
}

stonecutter {
    for ((old, currentName) in listOf(
        "keybinding.v1.KeyBindingHelper" to "keymapping.v1.KeyMappingHelper",
        "KeyBindingHelper.registerKeyBinding" to "KeyMappingHelper.registerKeyMapping"
    )) replacements.string { replace(old, currentName); direction = true }
    if (eval(current.version, ">=26.1")) {
        for ((old, currentName) in listOf(
            "GuiGraphics" to "GuiGraphicsExtractor", "\"render\"" to "\"extractRenderState\"",
            "render(" to "extractRenderState(", "drawString" to "text", "drawCenteredString" to "centeredText"
        )) replacements.string { replace(old, currentName); direction = true }
    }
}

tasks.processResources {
    inputs.property("version", project.version)
    inputs.property("minecraft", minecraftVersion)
    filesMatching("fabric.mod.json") {
        expand("version" to project.version, "minecraft" to minecraftVersion, "java" to 25)
    }
    exclude("META-INF/neoforge.mods.toml")
}

apply(from = rootProject.file("gradle/packaging.gradle.kts"))
