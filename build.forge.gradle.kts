plugins {
    id("java-library")
    id("net.neoforged.moddev.legacyforge")
}

val mcVersion = property("minecraft_version") as String
val forgeVersion = property("forge_version") as String
val modVersion = property("mod_version") as String
val javaVer = 17
val forgeMajor = forgeVersion.substringBefore(".")

version = "$modVersion+mc$mcVersion-forge"
group = property("maven_group") as String

base {
    archivesName.set("salasasa_for_minecraft")
}

extra["tileAssetsRoot"] = rootProject.projectDir.absolutePath
apply(from = rootProject.file("gradle/tile-assets.gradle"))
apply(from = rootProject.file("gradle/language-assets.gradle"))

repositories {
    mavenCentral()
    maven("https://maven.minecraftforge.net/")
}

val clientSourceSet = sourceSets.create("client") {
    compileClasspath += sourceSets.main.get().output + sourceSets.main.get().compileClasspath
    runtimeClasspath += sourceSets.main.get().output + sourceSets.main.get().runtimeClasspath
}

sourceSets {
    main {
        resources.srcDir(rootProject.file("src/forge/resources"))
    }
    test {
        compileClasspath += sourceSets.main.get().compileClasspath
        runtimeClasspath += sourceSets.main.get().runtimeClasspath
    }
}

legacyForge {
    version = "$mcVersion-$forgeVersion"

    runs {
        create("client") {
            client()
        }
        create("server") {
            server()
        }
    }

    mods {
        create("salasasa_for_minecraft") {
            sourceSet(sourceSets.main.get())
            sourceSet(clientSourceSet)
        }
    }
}

mixin {
    add(sourceSets.main.get(), "salasasa-seating.refmap.json")
    add(clientSourceSet, "satori-mahjong.refmap.json")
    config("salasasa-seating.mixins.json")
    config("satori-mahjong.mixins.json")
}

dependencies {
    annotationProcessor("org.spongepowered:mixin:0.8.5:processor")
    "clientAnnotationProcessor"("org.spongepowered:mixin:0.8.5:processor")
    testImplementation(platform("org.junit:junit-bom:5.11.4"))
    testImplementation("org.junit.jupiter:junit-jupiter")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

tasks.processResources {
    duplicatesStrategy = DuplicatesStrategy.EXCLUDE
    inputs.property("version", modVersion)
    inputs.property("minecraft_version", mcVersion)
    inputs.property("forge_version", forgeVersion)
    inputs.property("forge_major", forgeMajor)
    filesMatching("META-INF/mods.toml") {
        expand(
            "version" to modVersion,
            "minecraft_version" to mcVersion,
            "forge_version" to forgeVersion,
            "forge_major" to forgeMajor
        )
    }
    doLast {
        fileTree(destinationDir) { include("*.mixins.json") }.forEach { f ->
            val orig = f.readText(Charsets.UTF_8)
            var next = orig.replace("\"JAVA_21\"", "\"JAVA_17\"").replace("\"0.8.7\"", "\"0.8.5\"").replace(", \"GateConnectionAccess\"", ", \"WidgetHeightAccess\"")
            if (f.name == "satori-mahjong.mixins.json" && !next.contains("\"refmap\"")) {
                next = next.replace("\"injectors\"", "\"refmap\": \"satori-mahjong.refmap.json\",\n  \"injectors\"")
            }
            if (f.name == "salasasa-seating.mixins.json" && !next.contains("\"refmap\"")) {
                next = next.replace("\"injectors\"", "\"refmap\": \"salasasa-seating.refmap.json\",\n  \"injectors\"")
            }
            if (next != orig) f.writeText(next, Charsets.UTF_8)
        }
        val dataDir = destinationDir.resolve("data")
        if (dataDir.exists()) {
            dataDir.listFiles()?.filter { it.isDirectory }?.forEach { ns ->
                listOf("recipe" to "recipes", "loot_table" to "loot_tables", "advancement" to "advancements").forEach { (from, to) ->
                    val src = ns.resolve(from)
                    if (src.exists()) {
                        src.copyRecursively(ns.resolve(to), overwrite = true)
                        src.deleteRecursively()
                    }
                }
                val tagsDir = ns.resolve("tags")
                if (tagsDir.exists()) {
                    listOf("block" to "blocks", "item" to "items").forEach { (from, to) ->
                        val src = tagsDir.resolve(from)
                        if (src.exists()) {
                            src.copyRecursively(tagsDir.resolve(to), overwrite = true)
                            src.deleteRecursively()
                        }
                    }
                }
            }
        }
    }
}

tasks.named<ProcessResources>("processTestResources") {
    from(rootProject.file("src/gametest/resources")) {
        include("*.json")
        exclude("fabric.mod.json")
    }
}

tasks.named<Jar>("jar") {
    duplicatesStrategy = DuplicatesStrategy.EXCLUDE
    from(clientSourceSet.output)
    from(layout.buildDirectory.dir("mixin")) {
        include("*.refmap.json")
    }
    manifest {
        attributes("MixinConfigs" to "salasasa-seating.mixins.json,satori-mahjong.mixins.json")
    }
    archiveFileName.set("salasasa_for_minecraft-${modVersion}+mc${mcVersion}-forge.jar")
}

java {
    sourceCompatibility = JavaVersion.toVersion(javaVer)
    targetCompatibility = JavaVersion.toVersion(javaVer)
    withSourcesJar()
}

tasks.withType<JavaCompile>().configureEach {
    options.release.set(javaVer)
    options.encoding = "UTF-8"
}

tasks.test {
    useJUnitPlatform()
    systemProperty("java.io.tmpdir", layout.buildDirectory.dir("tmp/test").get().asFile.absolutePath)
    doFirst {
        layout.buildDirectory.dir("tmp/test").get().asFile.mkdirs()
    }
}

tasks.withType<AbstractArchiveTask>().configureEach {
    isPreserveFileTimestamps = false
    isReproducibleFileOrder = true
}
